package com.imageaiplatform.stage;

import com.imageaiplatform.auth.service.JwtTokenService;
import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.Filter;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"datasource.app.url=jdbc:h2:mem:stage-execution;DB_CLOSE_DELAY=-1","datasource.audit.url=jdbc:h2:mem:stage-execution-audit;DB_CLOSE_DELAY=-1","datasource.catalog.url=jdbc:h2:mem:stage-execution-catalog;DB_CLOSE_DELAY=-1","datasource.archive.url=jdbc:h2:mem:stage-execution-archive;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
class StageExecutionTest {
    static final Path ROOT=Path.of("target","stage-execution-"+UUID.randomUUID()).toAbsolutePath();
    static final Path PLUGINS=ROOT.resolve("plugins");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r)throws Exception{
        Files.createDirectories(PLUGINS);
        Files.writeString(PLUGINS.resolve("copy.py"),"""
            import shutil
            from pathlib import Path
            def run(inputs, parameters, work_directory):
                result={}
                for port in parameters.get('ports',['out']):
                    path=Path('outputs')/port/'copied.txt'
                    shutil.copyfile(inputs['in'][0]['path'],path);result[port]=[{'path':path.as_posix()}]
                print(parameters['prefix']);print('x'*10000)
                return result
            """);
        Files.writeString(PLUGINS.resolve("fork.py"),"""
            import time,shutil
            from pathlib import Path
            def run(inputs, parameters, work_directory):
                name=parameters['node'];barrier=Path(parameters['barrier'])
                if name in ('B','C'):
                    (barrier/(name+'.started')).write_text('ready')
                    other='C' if name=='B' else 'B';deadline=time.monotonic()+2
                    while not (barrier/(other+'.started')).exists():
                        if time.monotonic()>deadline: raise RuntimeError('independent branches did not overlap')
                        time.sleep(0.005)
                path=Path('outputs/out/copied.txt');shutil.copyfile(inputs['in'][0]['path'],path)
                return {'out':[{'path':path.as_posix()}]}
            """);
        Files.writeString(PLUGINS.resolve("fail.py"),"import sys\ndef run(inputs, parameters, work_directory):\n    print('script failure',file=sys.stderr)\n    sys.exit(7)\n");
        Files.writeString(PLUGINS.resolve("timeout.py"),"import time\ndef run(inputs, parameters, work_directory):\n    time.sleep(30)\n");
        Files.writeString(PLUGINS.resolve("escape.py"),"""
            from pathlib import Path
            def run(inputs, parameters, work_directory):
                path=Path('outputs/out/link.txt');path.symlink_to(Path(inputs['in'][0]['path']).resolve())
                return {'out':[{'path':path.as_posix()}]}
            """);
        Files.writeString(PLUGINS.resolve("bad-result.py"),"def run(inputs, parameters, work_directory):\n    return {}\n");
        r.add("app.stage-execution.work-directory",()->ROOT.resolve("work").toString());r.add("app.stage-execution.timeout",()->"PT3S");r.add("app.stage-execution.max-log-bytes",()->128);
        r.add("app.stage-execution.deployments[0].code-ref",()->"test-plugin");r.add("app.stage-execution.deployments[0].directory",()->PLUGINS.toString());
        r.add("app.stage-execution.runtimes[0].runtime-ref",()->"test-python");r.add("app.stage-execution.runtimes[0].executable",()->"python3");
        r.add("app.storage.artifacts.roots[local]",()->ROOT.resolve("artifacts").toString());
        r.add("app.storage.files.directory",()->ROOT.resolve("dataset").toString());
    }
    @Autowired WebApplicationContext context;@Autowired @Qualifier("springSecurityFilterChain") Filter security;
    @Autowired @Qualifier("appDataSource") DataSource source;@Autowired JwtTokenService tokens;@Autowired ArtifactService artifacts;
    @MockitoSpyBean StageExecutionDao runDao;
    JdbcTemplate jdbc;MockMvc mvc;final ObjectMapper json=new ObjectMapper();String input;
    @BeforeEach void setup(){
        jdbc=new JdbcTemplate(source);mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
        for(var table:new String[]{"stage_run_output","processor_attempt_output","processor_attempt_input","processor_attempt","processor_run","stage_run_input","stage_run","stage_input_binding","stage_processor_edge","stage_output","stage_processor_node","stage_input","stage_version","stage","processor_input","processor_output","processor_version","processor","dataset_version_draft","dataset_version_file","dataset_version_image","dataset_version","dataset_file_history","dataset_file","dataset_image_history","dataset_image","dataset","artifact_file","artifact","workspace_member","workspace","auth_user_role","auth_role_permission","auth_role","auth_user"})jdbc.update("DELETE FROM "+table);
        jdbc.update("INSERT INTO auth_role(role_code,display_name) VALUES('executor','Executor')");jdbc.update("INSERT INTO auth_role_permission(role_code,permission_code) SELECT 'executor',permission_code FROM auth_permission");
        for(var user:new String[]{"owner","outsider","unprivileged"}){
            jdbc.update("INSERT INTO auth_user(user_key,user_id,username,password_hash) VALUES(?,?,?,'unused')",user,user,user);
            if(!user.equals("unprivileged"))jdbc.update("INSERT INTO auth_user_role(user_key,role_code) VALUES(?,'executor')",user);
        }
        jdbc.update("INSERT INTO workspace(workspace_id,name,owner_user_key) VALUES('a','A','owner'),('b','B','outsider')");
        for(var u:new String[]{"owner","unprivileged"})jdbc.update("INSERT INTO workspace_member(workspace_id,user_key,role_code,status,joined_at) VALUES('a',?,'ADMIN','ACTIVE',CURRENT_TIMESTAMP)",u);
        jdbc.update("INSERT INTO workspace_member(workspace_id,user_key,role_code,status,joined_at) VALUES('b','outsider','ADMIN','ACTIVE',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO processor(processor_id,workspace_id,name) VALUES('p','a','Copy')");
        jdbc.update("INSERT INTO processor_version(processor_version_id,processor_id,version_no,status,execution_type,code_ref,entry_point,runtime_ref,contract_version,parameter_defaults_json) VALUES('pv','p',1,'PUBLISHED','PYTHON_SCRIPT','test-plugin','copy.py','test-python','2','{\"prefix\":\"base\"}')");
        jdbc.update("INSERT INTO processor_input(processor_input_id,processor_version_id,port_name,required) VALUES('pi','pv','in',TRUE)");
        jdbc.update("INSERT INTO processor_output(processor_output_id,processor_version_id,port_name) VALUES('po','pv','out')");
        jdbc.update("INSERT INTO stage(stage_id,workspace_id,name,created_by) VALUES('s','a','Stage','owner')");
        jdbc.update("INSERT INTO stage_version(stage_version_id,stage_id,version_no,status,revision,viewport_x,viewport_y,viewport_zoom) VALUES('sv','s',1,'PUBLISHED',1,0,0,1)");
        for(int i=1;i<=2;i++)jdbc.update("INSERT INTO stage_processor_node(processor_node_id,stage_version_id,client_key,processor_version_id,label,position_x,position_y,parameters_json) VALUES(?,'sv',?,'pv','Copy',0,0,'{\"prefix\":\"override\"}')","n"+i,"node"+i);
        jdbc.update("INSERT INTO stage_input(stage_input_id,stage_version_id,input_name,position_x,position_y) VALUES('si','sv','source',0,0)");
        jdbc.update("INSERT INTO stage_input_binding(binding_id,stage_input_id,target_processor_node_id,target_processor_input_id) VALUES('b','si','n1','pi')");
        jdbc.update("INSERT INTO stage_processor_edge(edge_id,stage_version_id,source_processor_node_id,source_processor_output_id,target_processor_node_id,target_processor_input_id) VALUES('e','sv','n1','po','n2','pi')");
        jdbc.update("INSERT INTO stage_output(stage_output_id,stage_version_id,output_name,source_processor_node_id,source_processor_output_id,position_x,position_y) VALUES('so','sv','result','n2','po',0,0)");
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated("owner",null,java.util.List.of()));
        var artifact=artifacts.createArtifact("a","files",null,null,null,null,false);input=artifact.artifactId();
        artifacts.addFile(input,"source.txt","text/plain",new ByteArrayInputStream("hello stage".getBytes()),11);artifacts.completeArtifact(input);
        SecurityContextHolder.clearContext();
    }
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    String bearer(String user){return "Bearer "+tokens.issue(user).value();}
    JsonNode execute(String body)throws Exception{return json.readTree(mvc.perform(post("/api/stages/s/versions/sv/runs").contentType("application/json").content(body).header("Authorization",bearer("owner"))).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());}
    String request(){return "{\"inputs\":{\"source\":{\"artifactId\":\""+input+"\"}}}";}
    void entry(String name){jdbc.update("UPDATE processor_version SET entry_point=? WHERE processor_version_id='pv'",name);}
    @Test void executesTwoRealPythonProcessorsAndPinsInputsOutputsAndLogs()throws Exception{
        jdbc.update("UPDATE processor_output SET constraints_json='{\"dataType\":\"model\",\"schemaName\":\"test-model\",\"schemaVersion\":\"1\"}' WHERE processor_output_id='po'");
        var result=execute(request());assertThat(result.at("/run/status").asText()).isEqualTo("SUCCEEDED");
        assertThat(result.get("processors").size()).isEqualTo(2);assertThat(result.get("attemptInputs").size()).isEqualTo(2);assertThat(result.get("attemptOutputs").size()).isEqualTo(2);
        assertThat(result.at("/inputs/0/artifactId").asText()).isEqualTo(input);
        for(var attempt:result.get("attempts")){assertThat(attempt.get("status").asText()).isEqualTo("SUCCEEDED");assertThat(attempt.get("stdoutText").asText()).startsWith("override").hasSizeLessThanOrEqualTo(128);}
        var finalId=result.at("/outputs/0/artifactId").asText();assertThat(finalId).isNotEqualTo(input);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated("owner",null,java.util.List.of()));
        assertThat(artifacts.artifact(finalId).dataType()).isEqualTo("model");assertThat(artifacts.artifact(finalId).schemaName()).isEqualTo("test-model");
        var file=artifacts.files(finalId).getFirst();try(var stream=artifacts.content(finalId,file.fileId()).contents()){assertThat(new String(stream.readAllBytes())).isEqualTo("hello stage");}SecurityContextHolder.clearContext();
        String runId=result.at("/run/runId").asText();mvc.perform(get("/api/stages/runs/"+runId).header("Authorization",bearer("owner"))).andExpect(status().isOk()).andExpect(jsonPath("$.run.status").value("SUCCEEDED"));
    }
    @Test void scriptFailureSkipsDownstreamAndPublishesNoStageOutput()throws Exception{
        entry("fail.py");var result=execute(request());assertThat(result.at("/run/status").asText()).isEqualTo("FAILED");
        assertThat(result.get("outputs")).isEmpty();assertThat(result.get("attempts").size()).isEqualTo(1);assertThat(result.at("/attempts/0/exitCode").asInt()).isEqualTo(7);
        assertThat(result.get("processors").findValuesAsText("status")).containsExactlyInAnyOrder("FAILED","SKIPPED");
    }
    @Test void timesOutAndRecordsFailure()throws Exception{
        entry("timeout.py");var started=System.nanoTime();var result=execute(request());assertThat(result.at("/attempts/0/status").asText()).isEqualTo("TIMED_OUT");assertThat(result.at("/run/status").asText()).isEqualTo("FAILED");assertThat((System.nanoTime()-started)/1_000_000_000).isLessThan(10);
    }
    @Test void rejectsSymlinkOutputAndMalformedResults()throws Exception{
        entry("escape.py");var result=execute(request());assertThat(result.at("/run/status").asText()).isEqualTo("FAILED");assertThat(result.get("attemptOutputs")).isEmpty();
        entry("bad-result.py");assertThat(execute(request()).at("/run/status").asText()).isEqualTo("FAILED");
    }
    @Test void rollsBackAllOutputArtifactsWhenRegistrationFails()throws Exception{
        jdbc.update("INSERT INTO processor_output(processor_output_id,processor_version_id,port_name) VALUES('extra','pv','extra')");
        jdbc.update("UPDATE stage_processor_node SET parameters_json='{\"prefix\":\"override\",\"ports\":[\"out\",\"extra\"]}'");
        int before=jdbc.queryForObject("SELECT COUNT(*) FROM artifact",Integer.class);var count=new AtomicInteger();
        doAnswer(invocation->{if(count.incrementAndGet()==2)throw new IllegalStateException("injected write failure");return invocation.callRealMethod();}).when(runDao).insertAttemptOutputRow(any());
        var result=execute(request());assertThat(result.at("/run/status").asText()).isEqualTo("FAILED");assertThat(result.get("attemptOutputs")).isEmpty();assertThat(result.get("outputs")).isEmpty();assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM artifact",Integer.class)).isEqualTo(before);
    }
    @Test void acceptsEmptyOptionalOutputsAndMapsUnboundInputsToEmptyLists()throws Exception{
        Files.writeString(PLUGINS.resolve("optional.py"),"""
            def run(inputs, parameters, work_directory):
                assert inputs['optional'] == []
                return {'out': []}
            """);
        entry("optional.py");
        jdbc.update("UPDATE processor_output SET constraints_json='{\"required\":false}'");
        jdbc.update("UPDATE processor_input SET required=FALSE");
        jdbc.update("INSERT INTO processor_input(processor_input_id,processor_version_id,port_name,required) VALUES('optional','pv','optional',FALSE)");
        var result=execute(request());
        assertThat(result.at("/run/status").asText()).isEqualTo("SUCCEEDED");
        assertThat(result.get("attempts").size()).isEqualTo(2);
        assertThat(result.get("attemptOutputs")).isEmpty();assertThat(result.get("outputs")).isEmpty();
    }
    @Test void finalPublicationFailureDoesNotExposePartialStageOutput()throws Exception{
        doThrow(new IllegalStateException("injected finalization failure")).when(runDao).insertOutputRow(any());
        var result=execute(request());assertThat(result.at("/run/status").asText()).isEqualTo("FAILED");assertThat(result.get("outputs")).isEmpty();
        assertThat(result.get("attemptOutputs").size()).isEqualTo(2);
    }
    @Test void validatesAdmissionPermissionsSpaceAndPublishedVersion()throws Exception{
        mvc.perform(post("/api/stages/s/versions/sv/runs").contentType("application/json").content(request())).andExpect(status().isUnauthorized());
        for(var user:new String[]{"outsider","unprivileged"})mvc.perform(post("/api/stages/s/versions/sv/runs").contentType("application/json").content(request()).header("Authorization",bearer(user))).andExpect(status().isForbidden());
        mvc.perform(post("/api/stages/s/versions/sv/runs").contentType("application/json").content("{\"inputs\":{}}").header("Authorization",bearer("owner"))).andExpect(status().isBadRequest());
        jdbc.update("UPDATE stage_version SET status='DRAFT' WHERE stage_version_id='sv'");mvc.perform(post("/api/stages/s/versions/sv/runs").contentType("application/json").content(request()).header("Authorization",bearer("owner"))).andExpect(status().isConflict());
        jdbc.update("UPDATE stage_version SET status='PUBLISHED' WHERE stage_version_id='sv'");jdbc.update("UPDATE processor_version SET code_ref='not-deployed' WHERE processor_version_id='pv'");
        mvc.perform(post("/api/stages/s/versions/sv/runs").contentType("application/json").content(request()).header("Authorization",bearer("owner"))).andExpect(status().isBadRequest());assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stage_run",Integer.class)).isZero();
    }
    @Test void executesForksInParallelAndJoinsOnlyAfterBothLongerBranchesCommit()throws Exception{
        var barrier=ROOT.resolve("barrier-"+UUID.randomUUID());Files.createDirectories(barrier);entry("fork.py");
        jdbc.update("DELETE FROM stage_processor_edge");jdbc.update("DELETE FROM stage_input_binding");jdbc.update("DELETE FROM stage_output");jdbc.update("DELETE FROM stage_processor_node");
        jdbc.update("INSERT INTO processor_input(processor_input_id,processor_version_id,port_name,required) VALUES('right','pv','right',FALSE)");
        for(var key:new String[]{"A","B","C","E","F","D"}){
            var parameters=json.createObjectNode().put("node",key).put("barrier",barrier.toString()).toString();
            jdbc.update("INSERT INTO stage_processor_node(processor_node_id,stage_version_id,client_key,processor_version_id,label,position_x,position_y,parameters_json) VALUES(?,'sv',?,'pv',?,0,0,?)",key,key,key,parameters);
        }
        jdbc.update("INSERT INTO stage_input_binding(binding_id,stage_input_id,target_processor_node_id,target_processor_input_id) VALUES('b','si','A','pi')");
        int number=0;for(var link:new String[][]{{"A","B"},{"A","C"},{"B","E"},{"C","F"},{"E","D"},{"F","D"}})
            jdbc.update("INSERT INTO stage_processor_edge(edge_id,stage_version_id,source_processor_node_id,source_processor_output_id,target_processor_node_id,target_processor_input_id) VALUES(?,'sv',?,'po',?,?)","edge"+(number++),link[0],link[1],link[0].equals("F")?"right":"pi");
        jdbc.update("INSERT INTO stage_output(stage_output_id,stage_version_id,output_name,source_processor_node_id,source_processor_output_id,position_x,position_y) VALUES('so','sv','result','D','po',0,0)");
        var result=execute(request());assertThat(result.at("/run/status").asText()).isEqualTo("SUCCEEDED");assertThat(result.get("attempts").size()).isEqualTo(6);
        var times=new java.util.HashMap<String,java.time.OffsetDateTime>();
        for(var attempt:result.get("attempts")){
            String node=jdbc.queryForObject("SELECT processor_node_id FROM processor_run WHERE processor_run_id=?",String.class,attempt.get("processorRunId").asText());
            times.put(node+"-start",java.time.OffsetDateTime.parse(attempt.get("startedAt").asText()));times.put(node+"-end",java.time.OffsetDateTime.parse(attempt.get("finishedAt").asText()));
        }
        assertThat(times.get("D-start")).isAfterOrEqualTo(times.get("E-end")).isAfterOrEqualTo(times.get("F-end"));
        assertThat(Files.exists(barrier.resolve("B.started"))).isTrue();assertThat(Files.exists(barrier.resolve("C.started"))).isTrue();
        assertThat(result.at("/run/createdBy").asText()).isEqualTo("owner");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM artifact WHERE created_by <> 'owner'",Integer.class)).isZero();
    }
    @Test void snapshotsFixedDatasetVersionAsArtifactInput()throws Exception{
        jdbc.update("INSERT INTO dataset(dataset_id,name,workspace_id,created_by) VALUES('d','Dataset','a','owner')");
        mvc.perform(multipart("/api/datasets/d/files").file(new org.springframework.mock.web.MockMultipartFile("file","old.txt","text/plain","fixed bytes".getBytes())).header("Authorization",bearer("owner"))).andExpect(status().isCreated());
        var response=mvc.perform(post("/api/datasets/d/versions").contentType("application/json").content("{}").header("Authorization",bearer("owner"))).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var version=json.readTree(response).get("versionId").asText();
        var result=execute("{\"inputs\":{\"source\":{\"datasetId\":\"d\",\"versionId\":\""+version+"\"}}}");
        assertThat(result.at("/run/status").asText()).isEqualTo("SUCCEEDED");assertThat(result.at("/inputs/0/datasetId").asText()).isEqualTo("d");assertThat(result.at("/inputs/0/datasetVersionId").asText()).isEqualTo(version);
    }
}
