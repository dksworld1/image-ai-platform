package com.imageaiplatform.inference;

import com.imageaiplatform.TestPython;
import com.imageaiplatform.auth.service.JwtTokenService;
import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.inference.dao.ModelInferenceDao;
import com.imageaiplatform.inference.domain.ModelInference.Input;
import com.imageaiplatform.inference.domain.ModelInference.Run;
import com.imageaiplatform.stage.service.JavaInstanceRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.Filter;
import java.io.ByteArrayInputStream;
import java.nio.file.*;
import java.time.OffsetDateTime;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"datasource.app.url=jdbc:h2:mem:model-inference;DB_CLOSE_DELAY=-1","datasource.audit.url=jdbc:h2:mem:model-inference-audit;DB_CLOSE_DELAY=-1","datasource.catalog.url=jdbc:h2:mem:model-inference-catalog;DB_CLOSE_DELAY=-1","datasource.archive.url=jdbc:h2:mem:model-inference-archive;DB_CLOSE_DELAY=-1","app.inference.max-concurrent-runs=1"})
@ActiveProfiles("test")
class ModelInferenceTest {
    static final Path ROOT=Path.of("target","model-inference-"+UUID.randomUUID()).toAbsolutePath().resolve("inference-test");
    @DynamicPropertySource static void settings(DynamicPropertyRegistry r)throws Exception {
        Files.createDirectories(ROOT);
        Files.writeString(ROOT.resolve("infer.py"),"""
            import json,time
            from pathlib import Path
            def run(inputs, parameters, work_directory):
                barrier=Path(parameters['barrier']);(barrier/'started').write_text('ready')
                deadline=time.monotonic()+10
                while not (barrier/'release').exists():
                    if time.monotonic()>deadline: raise ValueError('fixture barrier timed out')
                    time.sleep(.02)
                assert [i['internalName'] for i in inputs['source']] == ['a.png']
                assert Path(inputs['weights'][0]['path']).read_text() == 'trained-model-fixture'
                if inputs.get('truth'):
                    assert [i['internalName'] for i in inputs['truth']] == ['labels.csv']
                path=Path('outputs/predictions/result.json')
                path.write_text(json.dumps({'fixture':True,'inputs':sorted(k for k,v in inputs.items() if v)}))
                print('inference binding fixture succeeded')
                return {'predictions':[{'path':path.as_posix()}]}
            """);
        Files.writeString(ROOT.resolve("fail.py"),"def run(inputs,parameters,work_directory):\n    raise ValueError('inference fixture failed')\n");
        r.add("app.stage-execution.recovery-interval",()->"PT1H");
        r.add("app.stage-execution.plugin-root",()->ROOT.getParent().toString());
        r.add("app.stage-execution.runtimes[0].runtime-ref",()->"python");
        r.add("app.stage-execution.runtimes[0].executable", TestPython::executable);
        r.add("app.stage-execution.work-directory",()->ROOT.resolve("runs").toString());r.add("app.stage-execution.timeout",()->"PT15S");
        r.add("app.storage.artifacts.roots[work]",()->ROOT.resolve("runs").toString());
        r.add("app.storage.artifacts.roots[local]",()->ROOT.resolve("artifacts").toString());r.add("app.storage.images.directory",()->ROOT.resolve("dataset").toString());r.add("app.storage.files.directory",()->ROOT.resolve("dataset").toString());
    }
    @Autowired WebApplicationContext context; @Autowired @Qualifier("springSecurityFilterChain") Filter security;
    @Autowired @Qualifier("appDataSource") DataSource source; @Autowired JwtTokenService tokens; @Autowired ArtifactService artifacts;
    @Autowired com.imageaiplatform.pipeline.service.PipelineExecutionService pipelines;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean com.imageaiplatform.pipeline.dao.PipelineExecutionDao pipelineRuns;
    @Autowired ModelInferenceDao inference; @Autowired JavaInstanceRegistry instances;
    @Autowired com.imageaiplatform.stage.dao.GpuLeaseDao leases;
    @Autowired com.imageaiplatform.stage.service.DatasetInputArtifactService datasetArtifacts;
    @Autowired com.imageaiplatform.inference.service.ModelInferenceService inferenceService;
    JdbcTemplate jdbc; MockMvc mvc; ObjectMapper json=new ObjectMapper(); String version,model,foreignModel; Path barrier;
    String token(String user) { return "Bearer "+tokens.issue(user).value(); }
    @BeforeEach void setup()throws Exception {
        jdbc=new JdbcTemplate(source);mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
        for(var table:new String[]{"model_inference_input","model_inference_run","pipeline_run_output","pipeline_run_input","stage_run_output","artifact_provenance","processor_attempt_output","processor_attempt_input","processor_attempt","processor_run","stage_run_input","stage_run","pipeline_run","pipeline_input_binding","pipeline_stage_edge","pipeline_output","pipeline_stage_node","pipeline_input","pipeline_version","pipeline","stage_input_binding","stage_processor_edge","stage_output","stage_processor_node","stage_input","stage_version","stage","processor_input","processor_output","processor_version","processor","dataset_version_draft","dataset_version_file","dataset_version_image","dataset_version","dataset_file_history","dataset_file","dataset_image_history","dataset_image","dataset","artifact_file","artifact","workspace_member","workspace","auth_user_role","auth_role_permission","auth_role","auth_user"}) jdbc.update("DELETE FROM "+table);
        jdbc.update("INSERT INTO auth_role(role_code,display_name) VALUES('all','All')");jdbc.update("INSERT INTO auth_role_permission(role_code,permission_code) SELECT 'all',permission_code FROM auth_permission");
        for(var user:List.of("owner","outsider","unprivileged")) {
            jdbc.update("INSERT INTO auth_user(user_key,user_id,username,password_hash) VALUES(?,?,?,'unused')",user,user,user);
            if(!user.equals("unprivileged")) jdbc.update("INSERT INTO auth_user_role(user_key,role_code) VALUES(?,'all')",user);
        }
        jdbc.update("INSERT INTO workspace(workspace_id,name,owner_user_key) VALUES('space','Space','owner'),('other','Other','outsider')");
        jdbc.update("INSERT INTO workspace_member(workspace_id,user_key,role_code,status,joined_at) VALUES('space','owner','ADMIN','ACTIVE',CURRENT_TIMESTAMP),('space','unprivileged','MEMBER','ACTIVE',CURRENT_TIMESTAMP),('other','outsider','ADMIN','ACTIVE',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO dataset(dataset_id,name,workspace_id,created_by) VALUES('d','Images','space','owner')");
        var image=new java.awt.image.BufferedImage(2,2,java.awt.image.BufferedImage.TYPE_INT_RGB);var bytes=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(image,"png",bytes);
        mvc.perform(multipart("/api/datasets/d/images").file(new MockMultipartFile("file","a.png","image/png",bytes.toByteArray())).header("Authorization",token("owner"))).andExpect(status().isCreated());
        mvc.perform(multipart("/api/datasets/d/files").file(new MockMultipartFile("file","labels.csv","text/csv","a.png,normal".getBytes())).header("Authorization",token("owner"))).andExpect(status().isCreated());
        version=json.readTree(mvc.perform(post("/api/datasets/d/versions").header("Authorization",token("owner")).contentType("application/json").content("{}")).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("versionId").asText();
        model=model("owner","space");foreignModel=model("outsider","other");
        barrier=ROOT.resolve("barrier-"+UUID.randomUUID());Files.createDirectory(barrier);
        jdbc.update("INSERT INTO processor(processor_id,workspace_id,name) VALUES('p','space','Inference fixture')");
        jdbc.update("INSERT INTO processor_version(processor_version_id,processor_id,version_no,status,execution_type,code_ref,entry_point,runtime_ref,contract_version,parameter_defaults_json) VALUES('pv','p',1,'PUBLISHED','PYTHON_SCRIPT','inference-test','infer.py','python','2','{}')");
        jdbc.update("INSERT INTO processor_input(processor_input_id,processor_version_id,port_name,required) VALUES('source','pv','source',TRUE),('weights','pv','weights',TRUE),('truth','pv','truth',FALSE)");
        jdbc.update("INSERT INTO processor_output(processor_output_id,processor_version_id,port_name) VALUES('predictions','pv','predictions')");
        jdbc.update("INSERT INTO stage(stage_id,workspace_id,name,created_by) VALUES('s','space','Inference stage','owner')");jdbc.update("INSERT INTO stage_version(stage_version_id,stage_id,version_no,status,revision,viewport_x,viewport_y,viewport_zoom) VALUES('sv','s',1,'PUBLISHED',1,0,0,1)");
        jdbc.update("INSERT INTO stage_processor_node(processor_node_id,stage_version_id,client_key,processor_version_id,label,position_x,position_y,parameters_json) VALUES('node','sv','infer','pv','Infer',0,0,?)",json.createObjectNode().put("barrier",barrier.toString()).toString());
        for(var port:List.of("source","weights","truth")) {
            jdbc.update("INSERT INTO stage_input(stage_input_id,stage_version_id,input_name,description,position_x,position_y) VALUES(?,'sv',?,?,0,0)",port,port,port+" description");
            jdbc.update("INSERT INTO stage_input_binding(binding_id,stage_input_id,target_processor_node_id,target_processor_input_id) VALUES(?,?,'node',?)",port,port,port);
        }
        jdbc.update("INSERT INTO stage_output(stage_output_id,stage_version_id,output_name,source_processor_node_id,source_processor_output_id,position_x,position_y) VALUES('out','sv','predictions','node','predictions',0,0)");
    }
    String model(String actor,String workspace) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor,null,List.of()));
        try { var a=artifacts.createArtifact(workspace,"model",null,null,"Fixture weights",null,false);var bytes="trained-model-fixture".getBytes();artifacts.addFile(a.artifactId(),"model.bin","application/octet-stream",new ByteArrayInputStream(bytes),bytes.length);artifacts.completeArtifact(a.artifactId());return a.artifactId(); }
        finally { SecurityContextHolder.clearContext(); }
    }
    String body(boolean optional) {
        var inputs=json.createObjectNode();inputs.putObject("source").put("datasetId","d").put("versionId",version).put("kind","images");inputs.putObject("weights").put("artifactId",model);
        if(optional) inputs.putObject("truth").put("datasetId","d").put("versionId",version).put("kind","files");
        return json.createObjectNode().put("workspaceId","space").put("name","Prediction").put("stageVersionId","sv").set("inputs",inputs).toString();
    }
    JsonNode submit(String body)throws Exception { return json.readTree(mvc.perform(post("/api/model-inference/runs").header("Authorization",token("owner")).contentType("application/json").content(body)).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()); }
    JsonNode completed(String id)throws Exception {
        long deadline=System.nanoTime()+18_000_000_000L;JsonNode value;
        do { value=json.readTree(mvc.perform(get("/api/model-inference/runs/"+id).header("Authorization",token("owner"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());if(List.of("SUCCEEDED","FAILED").contains(value.at("/item/run/status").asText())) return value;Thread.sleep(30); } while(System.nanoTime()<deadline);
        throw new AssertionError("Inference did not complete: "+value);
    }
    @Test void resumesPartialPreparationAndRejectsStaleOwner()throws Exception {
        var now=OffsetDateTime.now();
        var current=instances.current();
        leases.insertInstance(new com.imageaiplatform.stage.domain.GpuLeaseRows.JavaInstance(
                "dead-preparer",current.hostId(),current.bootId(),current.pidNamespace(),2147483646L,
                now,now,now,"0","0"));
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated("owner",null,List.of()));
        String resolved;
        try { resolved=datasetArtifacts.create("space","d",version,"images"); }
        finally { SecurityContextHolder.clearContext(); }
        jdbc.update("""
            INSERT INTO model_inference_run(run_id,workspace_id,name,stage_version_id,status,
                preparing_instance_id,preparation_id,preparation_deadline_at,created_at,updated_at,created_by,updated_by)
            VALUES('partial','space','Partial','sv','PREPARING','dead-preparer','new-claim',?,?,?, 'owner','owner')
            """,now.plusMinutes(5),now,now);
        jdbc.update("""
            INSERT INTO model_inference_input(run_id,port_name,dataset_id,version_id,kind,display_name,
                resolved_artifact_id,created_at,updated_at,created_by,updated_by)
            VALUES('partial','source','d',?,'images','Source',?,?,?,'owner','owner')
            """,version,resolved,now,now);
        jdbc.update("""
            INSERT INTO model_inference_input(run_id,port_name,artifact_id,display_name,created_at,updated_at,created_by,updated_by)
            VALUES('partial','weights',?,'Weights',?,?,'owner','owner')
            """,model,now,now);
        assertThat(inference.resolveInput(Map.of("id","partial","port","weights","artifact",model,
                "preparation","old-claim","now",now,"actor","owner"))).isZero();
        long count=jdbc.queryForObject("SELECT COUNT(*) FROM artifact WHERE data_type='dataset'",Long.class);
        Files.writeString(barrier.resolve("release"),"ready");
        inferenceService.recoverPending();
        var result=completed("partial");
        assertThat(result.at("/item/run/status").asText()).as(result.toString()).isEqualTo("SUCCEEDED");
        assertThat(inference.inputs("partial")).filteredOn(i->i.portName().equals("source"))
                .extracting(Input::resolvedArtifactId).containsExactly(resolved);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM artifact WHERE data_type='dataset'",Long.class)).isEqualTo(count);
    }
    @Test void preparingHistoryKeepsSourceReferencesAndResolvedInputs()throws Exception {
        var created=OffsetDateTime.parse("2026-12-17T10:15:30.123456+09:00");
        var deadline=created.plusMinutes(2);
        var run=new Run("preparing","space","Prediction","sv",null,"PREPARING",instances.current().instanceId(),
                UUID.randomUUID().toString(),deadline,null,null,null,created,created,"owner","owner",null,null,null);
        inference.insert(run);
        var source=new Input(run.runId(),"source",null,"d",version,"images","Images",model,created,created,"owner","owner");
        var weights=new Input(run.runId(),"weights",model,null,null,null,"Weights",model,created,created,"owner","owner");
        inference.insertInput(source);
        inference.insertInput(weights);

        assertThat(inference.run(run.runId())).isEqualTo(run);
        assertThat(inference.item(run.runId()).run()).isEqualTo(run);
        assertThat(inference.inputs(run.runId())).containsExactly(source,weights);
        for(var invalid:List.of(
                new Input(run.runId(),"invalid",model,"d",version,"images","Both",model,created,created,"owner","owner"),
                new Input(run.runId(),"invalid",null,null,null,null,"Neither",model,created,created,"owner","owner"))) {
            assertThatThrownBy(()->inference.insertInput(invalid)).isInstanceOf(DataIntegrityViolationException.class);
        }
        mvc.perform(get("/api/model-inference/runs/"+run.runId()).header("Authorization",token("owner")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.item.run.status").value("PREPARING"))
                .andExpect(jsonPath("$.item.run.preparingInstanceId").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.item.run.preparationId").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.item.run.preparationDeadlineAt").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.inputs[0].resolvedArtifactId").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.inputs[1].artifactId").value(model));
    }
    JsonNode publishedPipelineRequest() throws Exception {
        var draft=json.readTree(mvc.perform(post("/api/pipelines").header("Authorization",token("owner")).contentType("application/json")
                .content("{\"workspaceId\":\"space\",\"name\":\"Infer pipeline\"}")).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        var pv=draft.at("/version/pipelineVersionId").asText();
        var path="/api/pipelines/"+draft.at("/pipeline/pipelineId").asText()+"/versions/"+pv;
        var graph=(com.fasterxml.jackson.databind.node.ObjectNode)draft.get("definition");
        var pos=json.createObjectNode().put("x",0).put("y",0);
        graph.withArray("stageNodes").addObject().put("key","infer").put("label","Inference").put("stageVersionId","sv").set("position",pos);
        for(var port:List.of("images","model")){
            graph.withArray("inputs").addObject().put("key",port).put("name",port).set("position",pos);
            graph.withArray("inputBindings").addObject().put("inputKey",port).put("targetStageNodeKey","infer").put("targetPort",port.equals("images")?"source":"weights");
        }
        graph.withArray("outputs").addObject().put("name","predictions").put("sourceStageNodeKey","infer").put("sourcePort","predictions").set("position",pos);
        mvc.perform(put(path+"/definition").header("Authorization",token("owner")).contentType("application/json").content(graph.toString())).andExpect(status().isOk());
        var request=json.createObjectNode().put("workspaceId","space").put("name","Prediction").put("pipelineVersionId",pv).put("useGpu",false);
        var inputs=request.putObject("inputs");
        inputs.putObject("images").put("datasetId","d").put("versionId",version).put("kind","images");
        inputs.putObject("model").put("artifactId",model);
        mvc.perform(post("/api/model-inference/runs").header("Authorization",token("owner")).contentType("application/json").content(request.toString())).andExpect(status().isBadRequest());
        mvc.perform(post(path+"/publish").header("Authorization",token("owner")).contentType("application/json")
                .content("{\"expectedRevision\":1}")).andExpect(status().isOk());
        return request;
    }

    @Test void invalidRuntimeFailsPipelineAndInferenceWithoutRetry() throws Exception {
        var request=publishedPipelineRequest();
        jdbc.update("UPDATE processor_version SET runtime_ref='missing' WHERE processor_version_id='pv'");
        var result=completed(submit(request.toString()).at("/run/runId").asText());
        assertThat(result.at("/item/run/status").asText()).isEqualTo("FAILED");
        assertThat(result.at("/item/run/error").asText()).contains("Inference","등록되지 않은 실행 환경");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stage_run",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processor_run",Integer.class)).isZero();
        assertThat(pipelines.recoverPending()).isZero();
    }

    @Test void temporaryLockFailureIsRetriedFromTheSameRun() throws Exception {
        var request=publishedPipelineRequest();
        Files.writeString(barrier.resolve("release"),"ready");
        org.mockito.Mockito.doThrow(new org.springframework.dao.CannotAcquireLockException("lock timeout"))
                .doCallRealMethod().when(pipelineRuns).lock(org.mockito.ArgumentMatchers.anyString());
        var id=submit(request.toString()).at("/run/runId").asText();
        org.mockito.Mockito.verify(pipelineRuns,org.mockito.Mockito.timeout(5000)).lock(org.mockito.ArgumentMatchers.anyString());
        assertThat(pipelines.recoverPending()).isOne();
        assertThat(completed(id).at("/item/run/status").asText()).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pipeline_run",Integer.class)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stage_run",Integer.class)).isOne();
    }

    @Test void publishedPipelineRunsWithPinnedInputsAndRecordsOutputs() throws Exception {
        var request=publishedPipelineRequest();
        var pv=request.get("pipelineVersionId").asText();
        Files.writeString(barrier.resolve("release"),"ready");
        var id=submit(request.toString()).at("/run/runId").asText();
        var result=completed(id);
        assertThat(result.at("/item/run/status").asText()).as(result.toString()).isEqualTo("SUCCEEDED");
        assertThat(result.at("/item/pipelineName").asText()).isEqualTo("Infer pipeline");
        assertThat(result.at("/item/run/stageRunId").asText("")).isNotBlank();
        assertThat(jdbc.queryForObject("""
            SELECT COUNT(*) FROM model_inference_run r JOIN pipeline_run p ON p.pipeline_run_id=r.pipeline_run_id
            JOIN pipeline_run_input i ON i.pipeline_run_id=p.pipeline_run_id
            JOIN model_inference_input b ON b.run_id=r.run_id AND b.resolved_artifact_id=i.artifact_id
            WHERE r.run_id=? AND p.pipeline_version_id=? AND p.use_gpu=FALSE
            """,Integer.class,id,pv)).isEqualTo(2);
        var file=result.at("/files/0");
        assertThat(file.path("portName").asText()).isEqualTo("predictions");
        var out=file.path("artifactId").asText();
        mvc.perform(get("/api/artifacts").param("workspaceId","space").param("q","Prediction").param("originType","INFERENCE").param("finalOnly","true")
                .header("Authorization",token("owner"))).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].artifactId").value(out))
                .andExpect(jsonPath("$.items[0].inferenceName").value("Prediction")).andExpect(jsonPath("$.items[0].finalPorts").value("predictions"));
        mvc.perform(get("/api/artifacts/"+out+"/provenance").param("fileCursor","").header("Authorization",token("owner")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.fileItems[0].checksum").isNotEmpty())
                .andExpect(jsonPath("$.fileItems[0].relativePath").doesNotHaveJsonPath());
        mvc.perform(get("/api/artifacts/"+out+"/provenance").header("Authorization",token("owner")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.links.length()").value(2))
                .andExpect(jsonPath("$.artifact.recordedVia").value("CAPTURED"));
        mvc.perform(get("/api/artifacts/"+model+"/provenance").param("direction","downstream").header("Authorization",token("owner")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.links[0].artifactId").value(out));

        mvc.perform(get("/api/artifacts").param("workspaceId","space").param("ids",model,out).header("Authorization",token("owner")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2));
        mvc.perform(get("/api/artifacts/"+foreignModel+"/provenance").header("Authorization",token("owner")))
                .andExpect(status().isForbidden());
        var page=json.readTree(mvc.perform(get("/api/artifacts").param("workspaceId","space").param("limit","1").header("Authorization",token("owner")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        mvc.perform(get("/api/artifacts").param("workspaceId","space").param("cursor",page.get("nextCursor").asText())
                .header("Authorization",token("owner"))).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2));
        jdbc.update("DELETE FROM auth_role_permission WHERE role_code='all' AND permission_code='model:inference:read'");
        jdbc.update("UPDATE model_inference_run SET name='Private run'");
        mvc.perform(get("/api/artifacts").param("workspaceId","space").param("q","Private run")
                .header("Authorization",token("owner"))).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));
        jdbc.update("INSERT INTO auth_role_permission(role_code,permission_code) VALUES('all','model:inference:read')");
        jdbc.update("DELETE FROM artifact_provenance");
        var seed=new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                new org.springframework.core.io.ClassPathResource("db/seed/app/common/V66__backfill_artifact_provenance.sql"));
        seed.execute(jdbc.getDataSource());
        seed.execute(jdbc.getDataSource());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM artifact_provenance WHERE recorded_via='BACKFILL'",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT dataset_id FROM artifact_provenance WHERE origin_type='DATASET_VERSION'",String.class)).isEqualTo("d");
        mvc.perform(get("/api/artifacts/"+out+"/provenance").header("Authorization",token("owner")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.links.length()").value(2));
        mvc.perform(get("/api/model-inference/runs/"+id+"/artifacts/"+file.path("artifactId").asText()+"/files/"+file.path("fileId").asText())
                .header("Authorization",token("owner"))).andExpect(status().isOk());
    }

    @Test void dynamicPortsQueuePinnedInputsAndDownloadOutputs()throws Exception {
        var choices=json.readTree(mvc.perform(get("/api/model-inference/stages?workspaceId=space").header("Authorization",token("owner"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        var ports=new HashMap<String,Boolean>();choices.at("/0/inputs").forEach(p->ports.put(p.get("name").asText(),p.get("required").asBoolean()));assertThat(ports).containsEntry("source",true).containsEntry("weights",true).containsEntry("truth",false);
        var catalog=mvc.perform(get("/api/model-inference/artifacts?workspaceId=space").header("Authorization",token("owner"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();assertThat(catalog).contains(model).doesNotContain(foreignModel);
        String first=submit(body(false)).at("/run/runId").asText();long deadline=System.nanoTime()+5_000_000_000L;while(!Files.exists(barrier.resolve("started"))&&System.nanoTime()<deadline)Thread.sleep(20);assertThat(Files.exists(barrier.resolve("started"))).isTrue();
        var second=submit(body(true));assertThat(second.at("/run/status").asText()).isEqualTo("QUEUED");
        assertThatThrownBy(()->jdbc.update("DELETE FROM dataset_version WHERE version_id=?",version)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        Files.writeString(barrier.resolve("release"),"ready");var result=completed(first);assertThat(result.at("/item/run/status").asText()).as(result.toString()).isEqualTo("SUCCEEDED");assertThat(result.at("/inputs").size()).isEqualTo(2);
        assertThat(inference.run(first)).extracting(Run::preparingInstanceId,Run::preparationId,Run::preparationDeadlineAt)
                .containsExactly(null,null,null);
        assertThat(inference.inputs(first)).extracting(Input::resolvedArtifactId).doesNotContainNull();
        assertThat(completed(second.at("/run/runId").asText()).at("/item/run/status").asText()).isEqualTo("SUCCEEDED");
        mvc.perform(get("/api/model-inference/runs?workspaceId=space").header("Authorization",token("owner"))).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        var f=result.at("/files/0");String path="/api/model-inference/runs/"+first+"/artifacts/"+f.get("artifactId").asText()+"/files/"+f.get("fileId").asText();
        assertThat(mvc.perform(get(path).header("Authorization",token("owner"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).contains("weights","source");
        mvc.perform(get(path).header("Authorization",token("outsider"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/model-inference/runs/"+first+"/artifacts/"+model+"/files/not-output").header("Authorization",token("owner"))).andExpect(status().isBadRequest());
    }
    @Test void invalidMissingAndCrossSpaceBindingsAreRejectedBeforeQueue()throws Exception {
        var body=body(false);var missing=json.readTree(body);((com.fasterxml.jackson.databind.node.ObjectNode)missing.get("inputs")).remove("weights");
        for(var invalid:List.of(missing.toString(),body.replace("\"source\":","\"unknown\":"),body.replace("\"images\"","\"invalid\""))) mvc.perform(post("/api/model-inference/runs").header("Authorization",token("owner")).contentType("application/json").content(invalid)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/model-inference/runs").header("Authorization",token("owner")).contentType("application/json").content(body.replace(model,foreignModel))).andExpect(status().isForbidden());
        jdbc.update("UPDATE stage_version SET status='DRAFT' WHERE stage_version_id='sv'");mvc.perform(post("/api/model-inference/runs").header("Authorization",token("owner")).contentType("application/json").content(body)).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM model_inference_run",Integer.class)).isZero();
    }
    @Test void failedStageIsRecordedWithLogs()throws Exception {
        jdbc.update("UPDATE processor_version SET entry_point='fail.py' WHERE processor_version_id='pv'");var run=submit(body(false));var result=completed(run.at("/run/runId").asText());
        assertThat(result.at("/item/run/status").asText()).isEqualTo("FAILED");assertThat(result.at("/item/run/error").asText()).contains("inference fixture failed");assertThat(result.get("files")).isEmpty();assertThat(result.at("/execution/attempts/0/status").asText()).isEqualTo("FAILED");
    }
    @Test void membershipAndPermissionsProtectExecutionAndHistory()throws Exception {
        mvc.perform(post("/api/model-inference/runs").contentType("application/json").content(body(false))).andExpect(status().isUnauthorized());
        for(var user:List.of("outsider","unprivileged")) {
            mvc.perform(post("/api/model-inference/runs").header("Authorization",token(user)).contentType("application/json").content(body(false))).andExpect(status().isForbidden());
            mvc.perform(get("/api/model-inference/runs?workspaceId=space").header("Authorization",token(user))).andExpect(status().isForbidden());
        }
    }
}
