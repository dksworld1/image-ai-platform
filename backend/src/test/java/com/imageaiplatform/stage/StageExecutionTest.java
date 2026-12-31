package com.imageaiplatform.stage;

import com.imageaiplatform.TestPython;
import com.imageaiplatform.auth.service.JwtTokenService;
import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.dao.GpuLeaseDao;
import com.imageaiplatform.stage.domain.PythonScriptRunner;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Device;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Lease;
import com.imageaiplatform.stage.service.JavaInstanceRegistry;
import com.imageaiplatform.stage.service.GpuDeviceRegistry;
import com.imageaiplatform.stage.service.GpuInputPreparation;
import com.imageaiplatform.stage.service.StageExecutionService;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.springframework.dao.DuplicateKeyException;
import com.imageaiplatform.stage.domain.StageExecutionRows.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.Filter;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.imageaiplatform.stage.domain.GpuDiscovery;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"datasource.app.url=jdbc:h2:mem:stage-execution;DB_CLOSE_DELAY=-1","datasource.audit.url=jdbc:h2:mem:stage-execution-audit;DB_CLOSE_DELAY=-1","datasource.catalog.url=jdbc:h2:mem:stage-execution-catalog;DB_CLOSE_DELAY=-1","datasource.archive.url=jdbc:h2:mem:stage-execution-archive;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
class StageExecutionTest {
    static final UUID TEST_ID=UUID.fromString(System.getProperty("dockerCrashId",UUID.randomUUID().toString()));
    static final Path ROOT=Path.of("target","stage-execution-"+TEST_ID).toAbsolutePath();
    static final Path PLUGINS=ROOT.resolve("test-plugin");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r)throws Exception{
        // 일반 이벤트 검증에서만 주기 복구를 지연한다. Docker 정리와 복구 JVM에는 실제 주기가 필요하다.
        if(!Boolean.getBoolean("dockerIT") && System.getProperty("dockerCrashId")==null)
            r.add("app.stage-execution.recovery-interval",()->"PT1H");
        Files.createDirectories(PLUGINS);
        if(System.getProperty("dockerCrashId")!=null) {
            r.add("datasource.app.url",()->System.getProperty("crashDb","jdbc:h2:file:"+ROOT.resolve("db")+";WRITE_DELAY=0"));
            r.add("app.stage-execution.execution-mode",()->System.getProperty("crashMode"));
        }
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
            import time
            from pathlib import Path
            def run(inputs, parameters, work_directory):
                name=parameters['node'];barrier=Path(parameters['barrier'])
                if name in ('B','C'):
                    (barrier/(name+'.started')).write_text('ready')
                    other='C' if name=='B' else 'B';deadline=time.monotonic()+2
                    while not (barrier/(other+'.started')).exists():
                        if time.monotonic()>deadline: raise RuntimeError('independent branches did not overlap')
                        time.sleep(0.005)
                def read(port):
                    return Path(inputs[port][0]['path']).read_text()
                def emit(port, value):
                    path=Path('outputs')/port/'value.txt'
                    path.write_text(value)
                    return [{'path':path.as_posix()}]
                value=read('in')+'-'+name
                if name in ('C','D'):
                    value+='|'+read('right')
                return {'out':emit('out',value),
                        'aux':emit('aux',name+':'+value) if name in ('A','D') else []}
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
        r.add("app.stage-execution.work-directory",()->ROOT.resolve("work").toString());r.add("app.stage-execution.timeout",()->System.getProperty("dockerCrashId")!=null?"PT180S":Boolean.getBoolean("dockerIT")?"PT60S":"PT3S");r.add("app.stage-execution.max-log-bytes",()->128);
        r.add("app.stage-execution.gpu-wait-timeout",()->"PT1S");
        r.add("app.stage-execution.plugin-root",()->ROOT.toString());
        r.add("app.stage-execution.runtimes[0].runtime-ref",()->"test-python");
        r.add("app.stage-execution.runtimes[0].executable", TestPython::executable);
        r.add("app.storage.artifacts.roots[local]",()->ROOT.resolve("artifacts").toString());
        r.add("app.storage.artifacts.roots[work]",()->ROOT.resolve("work").toString());
        r.add("app.storage.files.directory",()->ROOT.resolve("dataset").toString());
    }
    @Autowired WebApplicationContext context;@Autowired @Qualifier("springSecurityFilterChain") Filter security;
    @Autowired @Qualifier("appDataSource") DataSource source;@Autowired JwtTokenService tokens;@Autowired ArtifactService artifacts;
    @MockitoSpyBean StageExecutionDao runDao;
    @MockitoSpyBean PythonScriptRunner runner;
    @MockitoSpyBean com.imageaiplatform.stage.domain.StageExecutionCoordinator coordinator;
    @Autowired GpuLeaseDao leases;
    @Autowired JavaInstanceRegistry registry;
    @Autowired StageExecutionService execution;
    @Autowired GpuDeviceRegistry devices;
    @Autowired GpuInputPreparation preparation;
    @Autowired com.imageaiplatform.pipeline.service.PipelineExecutionService pipelineExecution;
    @Autowired com.imageaiplatform.pipeline.dao.PipelineExecutionDao pipelineRuns;
    @MockitoBean GpuDiscovery discovery;
    JdbcTemplate jdbc;MockMvc mvc;final ObjectMapper json=new ObjectMapper();String input;
    @BeforeEach void setup(){
        jdbc=new JdbcTemplate(source);mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
        for(var table:new String[]{"pipeline_run_output","pipeline_run_input","gpu_lease","stage_run_output","artifact_provenance","processor_attempt_output","processor_attempt_input","processor_attempt","processor_run","stage_run_input","stage_run","pipeline_run","pipeline_input_binding","pipeline_stage_edge","pipeline_output","pipeline_stage_node","pipeline_input","pipeline_version","pipeline","stage_input_binding","stage_processor_edge","stage_output","stage_processor_node","stage_input","stage_version","stage","processor_input","processor_output","processor_version","processor","dataset_version_draft","dataset_version_file","dataset_version_image","dataset_version","dataset_file_history","dataset_file","dataset_image_history","dataset_image","dataset","artifact_file","artifact","workspace_member","workspace","auth_user_role","auth_role_permission","auth_role","auth_user"})jdbc.update("DELETE FROM "+table);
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
    JsonNode execute(String body)throws Exception{
        var response=mvc.perform(post("/api/stages/s/versions/sv/runs").contentType("application/json")
                .content(body).header("Authorization",bearer("owner"))).andExpect(status().isAccepted())
                .andReturn().getResponse();
        var id=json.readTree(response.getContentAsString()).at("/run/runId").asText();
        awaitRun(id);
        return json.readTree(mvc.perform(get("/api/stages/runs/"+id).header("Authorization",bearer("owner")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
    void awaitRun(String id)throws Exception {
        for(int i=0;i<(Boolean.getBoolean("dockerIT")?3000:400);i++) {
            var state=jdbc.queryForObject("SELECT status FROM stage_run WHERE run_id=?",String.class,id);
            if(!"RUNNING".equals(state)) return;
            Thread.sleep(50);
        }
        throw new AssertionError("스테이지 실행이 종료되지 않았습니다.");
    }
    void createBranchPipeline() {
        jdbc.update("INSERT INTO pipeline(pipeline_id,workspace_id,name) VALUES('pipe','a','Pipeline')");
        jdbc.update("INSERT INTO pipeline_version(pipeline_version_id,pipeline_id,version_no,status,revision,viewport_x,viewport_y,viewport_zoom) VALUES('v','pipe',1,'PUBLISHED',1,0,0,1)");
        jdbc.update("INSERT INTO stage_input(stage_input_id,stage_version_id,input_name,position_x,position_y) VALUES('si2','sv','second',0,0)");
        for(var node:new String[]{"A","B","C","D"})
            jdbc.update("INSERT INTO pipeline_stage_node(stage_node_id,pipeline_version_id,client_key,stage_version_id,label,position_x,position_y) VALUES(?,'v',?,'sv',?,0,0)",node,node,node);
        jdbc.update("INSERT INTO pipeline_input(pipeline_input_id,pipeline_version_id,input_name,position_x,position_y) VALUES('in','v','source',0,0)");
        jdbc.update("INSERT INTO pipeline_input_binding(binding_id,pipeline_input_id,target_stage_node_id,target_stage_input_id) VALUES('bind','in','A','si')");
        for(var e:new String[][]{{"A","B","si"},{"A","C","si"},{"B","D","si"},{"C","D","si2"}})
            jdbc.update("INSERT INTO pipeline_stage_edge(edge_id,pipeline_version_id,source_stage_node_id,source_stage_output_id,target_stage_node_id,target_stage_input_id) VALUES(?,'v',?,'so',?,?)",
                    e[0]+e[1],e[0],e[1],e[2]);
        jdbc.update("INSERT INTO pipeline_output(pipeline_output_id,pipeline_version_id,output_name,source_stage_node_id,source_stage_output_id,position_x,position_y) VALUES('out','v','result','D','so',0,0)");
    }
    String startPipeline() throws Exception { return startPipeline(""); }
    String startPipeline(String device) throws Exception {
        var response=mvc.perform(post("/api/pipelines/pipe/versions/v/runs").header("Authorization",bearer("owner"))
                .contentType("application/json").content("{"+device+"\"inputs\":{\"source\":\""+input+"\"}}"))
                .andExpect(status().isAccepted()).andReturn().getResponse();
        return json.readTree(response.getContentAsString()).at("/run/pipelineRunId").asText();
    }
    @Test @Transactional("appTransactionManager")
    void rolledBackPipelineNeverDispatchesItsStage() throws Exception {
        createBranchPipeline();
        var id=startPipeline();
        assertThat(pipelineRuns.stages(id)).isEmpty();
        verify(coordinator,never()).dispatch(any());
        org.springframework.test.context.transaction.TestTransaction.flagForRollback();
        org.springframework.test.context.transaction.TestTransaction.end();
        assertThat(pipelineRuns.run(id)).isNull();
        verify(coordinator,never()).dispatch(any());
    }

    @Test void eventsAdvanceBranchesAndJoinWithoutScheduler() throws Exception {
        createBranchPipeline();
        // GPU가 허용되어도 CPU 프로세서는 임대 없이 실행하고 import 전에 CUDA를 숨긴다.
        Files.writeString(PLUGINS.resolve("cpu.py"),"""
            import os
            assert os.environ["CUDA_VISIBLE_DEVICES"] == ""
            """+Files.readString(PLUGINS.resolve("copy.py")));
        entry("cpu.py");
        var id=startPipeline("\"useGpu\":true,");
        for(int i=0;i<400 && "RUNNING".equals(pipelineRuns.run(id).status());i++) Thread.sleep(50);
        assertThat(pipelineRuns.run(id).status()).isEqualTo("SUCCEEDED");
        assertThat(pipelineRuns.stages(id)).extracting(s->s.stageNodeId()).containsExactlyInAnyOrder("A","B","C","D");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processor_run WHERE use_gpu=FALSE",Integer.class)).isEqualTo(8);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM gpu_lease",Integer.class)).isZero();
        assertThat(pipelineRuns.outputs(id)).hasSize(1);
    }

    @Test void resumesPipelineBranchesWithoutDuplicatingTheJoin() throws Exception {
        createBranchPipeline();
        // 접수 커밋 직후 첫 워커 제출만 유실시킨다.
        doNothing().doCallRealMethod().when(coordinator).dispatch(any());
        jdbc.update("UPDATE processor_version SET gpu_required=TRUE WHERE processor_version_id='pv'");
        jdbc.update("UPDATE stage_processor_node SET parameters_json=?", """
                {"device":"cuda","accelerator":"custom"}
                """);
        var id=startPipeline("\"useGpu\":false,");
        assertThat(pipelineRuns.stages(id)).isEmpty();
        assertThat(pipelineRuns.recoverable()).extracting(r->r.pipelineRunId()).contains(id);
        assertThat(jdbc.queryForObject("SELECT use_gpu FROM pipeline_run WHERE pipeline_run_id=?",Boolean.class,id)).isFalse();
        var initial=com.imageaiplatform.pipeline.domain.PipelineExecutionContext.from(pipelineRuns.run(id),pipelineRuns.inputs(id));
        assertThat(initial.inputArtifacts()).containsValue(input);
        assertThat(initial.useGpu()).isFalse();
        try(var pool=Executors.newFixedThreadPool(2)) {
            for(int i=0;i<(Boolean.getBoolean("dockerIT")?3000:400);i++) {
                var a=pool.submit(pipelineExecution::recoverPending);
                var b=pool.submit(pipelineExecution::recoverPending);
                a.get(10,TimeUnit.SECONDS);b.get(10,TimeUnit.SECONDS);
                if(!"RUNNING".equals(jdbc.queryForObject("SELECT status FROM pipeline_run WHERE pipeline_run_id=?",String.class,id)))break;
                Thread.sleep(50);
            }
        }
        assertThat(jdbc.queryForObject("SELECT status FROM pipeline_run WHERE pipeline_run_id=?",String.class,id))
                .as("pipeline=%s stages=%s",jdbc.queryForList("SELECT status,error FROM pipeline_run"),
                        jdbc.queryForList("SELECT stage_node_id,status,error FROM stage_run")).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stage_run WHERE pipeline_run_id=?",Integer.class,id)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stage_run WHERE pipeline_run_id=? AND stage_node_id='D'",Integer.class,id)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processor_run p JOIN stage_run s ON s.run_id=p.run_id WHERE s.pipeline_run_id=? AND p.use_gpu=FALSE",Integer.class,id)).isGreaterThanOrEqualTo(4);
        for(var stage:pipelineRuns.stages(id)) {
            var parent=pipelineRuns.parentOfStage(stage.runId());
            assertThat(com.imageaiplatform.pipeline.domain.PipelineExecutionContext.from(parent,pipelineRuns.inputs(parent.pipelineRunId())))
                    .isEqualTo(initial);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pipeline_run_output WHERE pipeline_run_id=?",Integer.class,id)).isOne();
        var plans=jdbc.queryForList("SELECT parameters_json FROM processor_run WHERE use_gpu=FALSE",String.class);
        assertThat(plans).hasSize(8);
        for(var plan:plans) {
            assertThat(json.readTree(plan).path("device").asText()).isEqualTo("cuda");
            assertThat(json.readTree(plan).path("accelerator").asText()).isEqualTo("custom");
        }
        mvc.perform(get("/api/pipelines/runs/"+id).header("Authorization",bearer("owner"))).andExpect(status().isOk());
        mvc.perform(get("/api/pipelines/runs/"+id).header("Authorization",bearer("outsider"))).andExpect(status().isForbidden());
        pipelineExecution.recoverPending();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stage_run WHERE pipeline_run_id=?",Integer.class,id)).isEqualTo(4);
    }
    @Test void failedPipelineDoesNotStartDependentStages() throws Exception {
        createBranchPipeline();
        entry("fail.py");
        var id=startPipeline();
        String state="RUNNING";
        for(int i=0;i<400&&"RUNNING".equals(state);i++) {
            state=jdbc.queryForObject("SELECT status FROM pipeline_run WHERE pipeline_run_id=?",String.class,id);
            if("RUNNING".equals(state))Thread.sleep(50);
        }
        assertThat(state).isEqualTo("FAILED");
        pipelineExecution.recoverPending();
        assertThat(jdbc.queryForList("SELECT stage_node_id FROM stage_run WHERE pipeline_run_id=?",String.class,id))
                .containsExactly("A");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pipeline_run_output WHERE pipeline_run_id=?",Integer.class,id)).isZero();
    }
    @Test void failedPipelineSkipsWaitingProcessorsInOtherBranches() {
        createBranchPipeline();
        jdbc.update("INSERT INTO pipeline_run(pipeline_run_id,pipeline_version_id,workspace_id,status,started_at,created_at,updated_at,created_by,updated_by) VALUES('pr','v','a','RUNNING',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'owner','owner')");
        jdbc.update("INSERT INTO stage_run(run_id,stage_version_id,workspace_id,status,started_at,pipeline_run_id,stage_node_id,created_by) VALUES('b-run','sv','a','FAILED',CURRENT_TIMESTAMP,'pr','B','owner'),('c-run','sv','a','RUNNING',CURRENT_TIMESTAMP,'pr','C','owner')");
        jdbc.update("INSERT INTO processor_run(processor_run_id,run_id,processor_node_id,processor_version_id,status,parameters_json,created_by) VALUES('waiting','c-run','n1','pv','WAITING','{}','owner')");
        pipelineExecution.recoverPending();
        assertThat(jdbc.queryForObject("SELECT status FROM pipeline_run WHERE pipeline_run_id='pr'",String.class)).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT status FROM processor_run WHERE processor_run_id='waiting'",String.class)).isEqualTo("SKIPPED");
    }
    String request(){return "{\"inputs\":{\"source\":{\"artifactId\":\""+input+"\"}}}";}
    void entry(String name){jdbc.update("UPDATE processor_version SET entry_point=? WHERE processor_version_id='pv'",name);}
    @Test void registeringSameGpuConcurrentlyPreservesTheFirstRow() throws Exception {
        var uuid=UUID.randomUUID().toString();
        var gate=new CyclicBarrier(2);
        try(var pool=Executors.newFixedThreadPool(2)){
            var a=pool.submit(()->{gate.await(5,TimeUnit.SECONDS);return devices.register(uuid,"first",4096L);});
            var b=pool.submit(()->{gate.await(5,TimeUnit.SECONDS);return devices.register(uuid,"second",8192L);});
            var device=a.get(10,TimeUnit.SECONDS);
            assertThat(b.get(10,TimeUnit.SECONDS)).isEqualTo(device);
            assertThat(leases.device(uuid)).isEqualTo(device);
            jdbc.update("UPDATE gpu_device SET status='INACTIVE' WHERE gpu_uuid=?",uuid);
            var stored=devices.register(uuid,"changed",2048L);
            assertThat(stored.status()).isEqualTo("INACTIVE");
            assertThat(stored.totalMib()).isEqualTo(device.totalMib());
        }
    }
    @Test void gpuRequiredVersionWaitsWithoutRunningWhenNoDeviceIsAvailable() throws Exception {
        jdbc.update("UPDATE processor_version SET gpu_required=TRUE WHERE processor_version_id='pv'");
        var result=execute(request());
        assertThat(result.at("/run/status").asText()).isEqualTo("FAILED");
        assertThat(result.get("attempts")).isEmpty();
    }
    @Autowired com.imageaiplatform.stage.domain.StageExecutionProperties stageSettings;


    @Test @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="dockerIT",matches="true")
    void dockerCpuPreservesCudaParameterAndReportsPluginGuidance() throws Exception {
        createBranchPipeline();
        var torchPlugin=Files.createDirectories(ROOT.resolve("torch-plugin"));
        Files.copy(Path.of("plugins/local/image-classification-train-torch-v1/processor.py"),torchPlugin.resolve("processor.py"));
        jdbc.update("UPDATE processor_version SET gpu_required=TRUE,code_ref='torch-plugin',entry_point='processor.py',runtime_ref='pytorch:torch251-cu124-v1' WHERE processor_version_id='pv'");
        jdbc.update("UPDATE stage_processor_node SET parameters_json=?", "{\"device\":\"cuda\"}");
        var id=startPipeline("\"useGpu\":false,");
        for(int i=0;i<1500 && "RUNNING".equals(pipelineRuns.run(id).status());i++) Thread.sleep(50);
        var result=pipelineRuns.run(id);
        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.error()).contains("device=cuda","프로세서 설정","cpu");
        assertThat(pipelineRuns.stages(id)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM gpu_lease",Integer.class)).isZero();
    }

    @Test @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="dockerIT",matches="true")
    void dockerCpuAndGpu() throws Exception {
        var candidates=new GpuDiscovery(stageSettings).devices();
        assertThat(candidates).isNotEmpty();
        when(discovery.devices()).thenReturn(candidates);
        jdbc.update("UPDATE processor_version SET runtime_ref='pytorch:torch251-cu124-v1' WHERE processor_version_id='pv'");
        Files.move(PLUGINS.resolve("copy.py"),PLUGINS.resolve("docker_plugin.py"));
        jdbc.update("UPDATE processor_version SET entry_point='docker_plugin.py' WHERE processor_version_id='pv'");
        var source=Files.readString(PLUGINS.resolve("docker_plugin.py"));
        for(boolean gpu:new boolean[]{false,true}) {
            jdbc.update("UPDATE processor_version SET gpu_required=? WHERE processor_version_id='pv'",gpu);
            Files.writeString(PLUGINS.resolve("docker_plugin.py"),"import torch\nassert torch.cuda.device_count()=="+(gpu?1:0)+"\n"
                    +(gpu?"assert torch.ones(1,device='cuda:0').item()==1\n":"")+source);
            if(!gpu) doThrow(new org.springframework.dao.TransientDataAccessResourceException("retry"))
                    .doCallRealMethod().when(runDao).insertAttemptOutputRow(any());
            var result=execute(request());
            var id=result.at("/run/runId").asText();
            assertThat(result.at("/run/status").asText()).as(result.toString()).isEqualTo("SUCCEEDED");
            assertThat(runDao.run(id).executionMode()).isEqualTo("DOCKER");
            assertThat(runDao.attempts(id)).hasSize(2);
            for(var attempt:runDao.attempts(id)) {
                assertThat(attempt.gpu().executionGroupType()).isEqualTo("DOCKER");
                for(int n=0;n<200 && jdbc.queryForObject("SELECT container_cleaned_at IS NULL FROM processor_attempt WHERE attempt_id=?",Boolean.class,attempt.attemptId());n++)
                    Thread.sleep(100);
                assertThat(jdbc.queryForObject("SELECT container_cleanup_reason FROM processor_attempt WHERE attempt_id=?",String.class,attempt.attemptId())).isEqualTo("REMOVED");
            }
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM gpu_lease WHERE state='RELEASED'",Integer.class)).isEqualTo(gpu?2:0);
        }
    }
    @Test @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="dockerIT",matches="true")
    void dockerCrashRecovery() throws Exception {
        verifyCrash(false);
    }

    @Test @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="dockerIT",matches="true")
    void dockerConcurrentRecovery() throws Exception {
        verifyCrash(true);
    }

    private void verifyCrash(boolean concurrent) throws Exception {
        var id=UUID.randomUUID();
        var root=ROOT.resolveSibling("stage-execution-"+id);
        Files.createDirectories(root);
        var launcher=worker(id,root,"docker",null);
        try {
            for(int i=0;i<900 && launcher.isAlive() && !Files.exists(root.resolve("ready"));i++) Thread.sleep(100);
            assertThat(Files.exists(root.resolve("ready")) && launcher.isAlive()).as(root.resolve("docker.log").toString()).isTrue();
        } finally {
            launcher.destroyForcibly().waitFor();
        }
        var workers=new java.util.LinkedHashMap<String,Process>();
        var server=concurrent?org.h2.tools.Server.createTcpServer("-tcpPort","0","-baseDir",root.toString(),"-ifExists").start():null;
        try {
            for(String name:concurrent?java.util.List.of("a","b"):java.util.List.of("native"))
                workers.put(name,worker(id,root,name,server));
            for(var entry:workers.entrySet()) {
                var child=entry.getValue();
                var log=root.resolve(entry.getKey()+".log").toString();
                assertThat(child.waitFor(150,java.util.concurrent.TimeUnit.SECONDS)).as(log).isTrue();
                assertThat(child.exitValue()).as(log).isZero();
            }
            if(concurrent) assertThat(java.util.List.of(Files.readString(root.resolve("a.claim")),
                    Files.readString(root.resolve("b.claim")))).containsExactlyInAnyOrder("1","0");
        } finally {
            for(var child:workers.values()) child.destroyForcibly().waitFor();
            if(server!=null) server.stop();
        }
    }

    private Process worker(UUID id,Path root,String name,org.h2.tools.Server server) throws Exception {
        var builder=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                "-cp",System.getProperty("java.class.path"),"-DdockerCrashId="+id,
                "-DcrashMode="+(name.equals("docker")?"docker":"native"));
        if(server!=null) builder.command().addAll(java.util.List.of("-Dcontender="+name,
                "-DcrashDb=jdbc:h2:tcp://127.0.0.1:"+server.getPort()+"/db;LOCK_TIMEOUT=15000"));
        builder.command().add(CrashWorker.class.getName());
        return builder.redirectErrorStream(true).redirectOutput(root.resolve(name+".log").toFile()).start();
    }

    // 두 JVM 모두 같은 복구 후보를 읽은 뒤 직접 recover를 호출한다.
    static class Contender extends StageExecutionTest {
        @MockitoBean com.imageaiplatform.stage.service.GpuRecoveryScheduler scheduler;
        @Autowired com.imageaiplatform.stage.service.DockerAttemptService docker;
    }

    public static class CrashWorker {
        public static void main(String[] args) {
            try {
                StageExecutionTest test=System.getProperty("contender")==null?new StageExecutionTest():new Contender();
                new org.springframework.test.context.TestContextManager(test.getClass()).prepareTestInstance(test);
                test.crashPhase();
                System.exit(0);
            } catch(Throwable failure) {
                failure.printStackTrace();
                System.exit(1);
            }
        }
    }

    private void crashPhase() throws Exception {
        when(discovery.devices()).thenReturn(new GpuDiscovery(stageSettings).devices());
        var ready=ROOT.resolve("ready");
        if("docker".equals(System.getProperty("crashMode"))) {
            setup();
            jdbc.update("UPDATE processor_version SET gpu_required=TRUE,runtime_ref='pytorch:torch251-cu124-v1' WHERE processor_version_id='pv'");
            var script=PLUGINS.resolve("copy.py");
            Files.writeString(script,Files.readString(script).replace("    result={}","""
                    \s   import time
                    \s   Path('entered').touch(exist_ok=False)
                    \s   for _ in range(1200):
                    \s       if Path('continue').exists(): break
                    \s       time.sleep(0.1)
                    \s   result={}
                    """));
            mvc.perform(post("/api/stages/s/versions/sv/runs").contentType("application/json").content(request())
                    .header("Authorization",bearer("owner"))).andExpect(status().isAccepted());
            var id=jdbc.queryForObject("SELECT run_id FROM stage_run",String.class);
            for(int i=0;i<600;i++) {
                for(var a:runDao.attempts(id)) {
                    if(a.gpu().workRelativePath()!=null && Files.exists(stageSettings.workDirectory()
                            .resolve(a.gpu().workRelativePath()).resolve("entered"))) {
                        Files.writeString(ROOT.resolve("attempt"),a.attemptId());
                        Files.createFile(ready);
                        Thread.sleep(120000);
                        throw new AssertionError("JVM 종료 대기 초과");
                    }
                }
                Thread.sleep(100);
            }
            throw new AssertionError("컨테이너 진입 대기 초과");
        }
        jdbc=new JdbcTemplate(source);
        var id=jdbc.queryForObject("SELECT run_id FROM stage_run",String.class);
        var first=Files.readString(ROOT.resolve("attempt"));
        var attempts=runDao.attempts(id);
        assertThat(attempts).singleElement().satisfies(a->assertThat(a.attemptId()).isEqualTo(first));
        if(this instanceof Contender) {
            var name=System.getProperty("contender");
            var candidate=runDao.recoverableRuns().getFirst();
            var peer=ROOT.resolve(name.equals("a")?"b.ready":"a.ready");
            Files.createFile(ROOT.resolve(name+".ready"));
            for(int i=0;i<600 && !Files.exists(peer);i++) Thread.sleep(50);
            assertThat(peer).exists();
            doAnswer(call->{
                var count=(Integer)call.callRealMethod();
                Files.writeString(ROOT.resolve(name+".claim"),count.toString());
                return count;
            }).when(runDao).setExecutionOwner(any());
            execution.recover(candidate);
            if("0".equals(Files.readString(ROOT.resolve(name+".claim")))) return;
        }
        Files.createFile(stageSettings.workDirectory().resolve(attempts.getFirst().gpu().workRelativePath()).resolve("continue"));
        for(int i=0;i<600;i++) {
            if(this instanceof Contender winner && i%20==0) winner.docker.sweep(registry.current().hostId());
            if(jdbc.queryForObject("SELECT COUNT(*) FROM processor_attempt WHERE container_cleanup_reason='REMOVED'",Integer.class)==2
                    && "SUCCEEDED".equals(runDao.run(id).status())) break;
            Thread.sleep(100);
        }
        assertThat(runDao.run(id).status()).isEqualTo("SUCCEEDED");
        assertThat(runDao.attempts(id)).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processor_attempt WHERE execution_group_type='DOCKER' AND container_cleanup_reason='REMOVED'",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM gpu_lease WHERE state='RELEASED'",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stage_run_output",Integer.class)).isOne();
    }

    @Test void executesGpuNodesThroughSupervisorAndReleasesTheirLeases() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("os.name").startsWith("Windows"));
        when(discovery.devices()).thenReturn(java.util.List.of(new GpuDiscovery.Candidate(
                "GPU-12345678-1234-1234-1234-123456789abc","Test GPU",8192L)));
        jdbc.update("UPDATE processor_version SET gpu_required=TRUE WHERE processor_version_id='pv'");
        var result=execute(request());
        assertThat(result.at("/run/status").asText()).as(result.at("/run/error").asText()).isEqualTo("SUCCEEDED");
        assertThat(result.get("attempts")).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM gpu_lease WHERE state='RELEASED'",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processor_attempt WHERE execution_group_id IS NOT NULL AND execution_finished_at IS NOT NULL",
                Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processor_attempt WHERE monitor_executable=?",Integer.class,TestPython.executable())).isEqualTo(2);
        // 마지막 프로세서 완료 후 스테이지 출력 커밋 직전에 JVM이 종료된 상태를 재현한다.
        registerDeadJvm("completed-jvm");
        var runId=jdbc.queryForObject("SELECT run_id FROM stage_run",String.class);
        jdbc.update("DELETE FROM stage_run_output WHERE run_id=?",runId);
        jdbc.update("UPDATE stage_run SET status='RUNNING',finished_at=NULL,execution_owner_instance_id='completed-jvm' WHERE run_id=?",runId);
        jdbc.update("UPDATE processor_version SET runtime_ref='removed' WHERE processor_version_id='pv'");
        execution.recover(new RecoveryRun(runId,"completed-jvm"));
        awaitRun(runId);
        assertThat(runDao.run(runId).status()).isEqualTo("SUCCEEDED");
        assertThat(runDao.attempts(runId)).hasSize(2);
    }
    private void registerDeadJvm(String instanceId) {
        var current=registry.current();
        var now=leases.now();
        var dead=new com.imageaiplatform.stage.domain.GpuLeaseRows.JavaInstance(instanceId,current.hostId(),
                current.bootId(),current.pidNamespace(),2147483646L,now,now,now,"0","0");
        leases.insertInstance(dead);
    }
    @Test void takesOverDeadJvmAndResumesWaitingGpuStageOnce() throws Exception {
        var current=registry.current();
        registerDeadJvm("dead-jvm");
        jdbc.update("UPDATE processor_version SET gpu_required=TRUE WHERE processor_version_id='pv'");
        jdbc.update("INSERT INTO stage_run(run_id,stage_version_id,workspace_id,status,started_at,created_by,execution_owner_instance_id) VALUES('recover','sv','a','RUNNING',CURRENT_TIMESTAMP,'owner','dead-jvm')");
        jdbc.update("INSERT INTO stage_run_input(run_input_id,run_id,stage_input_id,artifact_id,created_by) VALUES('ri','recover','si',?,'owner')",input);
        jdbc.update("INSERT INTO processor_run(processor_run_id,run_id,processor_node_id,processor_version_id,status,parameters_json,created_by) VALUES('rp1','recover','n1','pv','WAITING','{}','owner'),('rp2','recover','n2','pv','WAITING','{}','owner')");
        var candidate=new RecoveryRun("recover","dead-jvm");
        org.mockito.Mockito.doThrow(new org.springframework.dao.TransientDataAccessResourceException("retry"))
                .doCallRealMethod().when(runDao).processors("recover");
        org.assertj.core.api.Assertions.assertThatThrownBy(()->execution.recover(candidate))
                .isInstanceOf(org.springframework.dao.TransientDataAccessResourceException.class);
        assertThat(jdbc.queryForObject("SELECT execution_owner_instance_id FROM stage_run WHERE run_id='recover' AND status='RUNNING'",String.class))
                .isEqualTo("dead-jvm");
        execution.recover(candidate);
        execution.recover(candidate);
        awaitRun("recover");
        assertThat(jdbc.queryForObject("SELECT execution_owner_instance_id FROM stage_run WHERE run_id='recover'",String.class))
                .isEqualTo(current.instanceId());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processor_attempt",Integer.class)).isZero();
    }
    @Test @Transactional("appTransactionManager")
    void registersNewIdentityForEachStartupWithoutOverwritingLastProcess() {
        var first=registry.current();
        var restarted=new JavaInstanceRegistry(leases);
        restarted.run(null);
        var second=restarted.current();
        assertThat(first.instanceId()).isNotEqualTo(second.instanceId());
        assertThat(first.pid()).isEqualTo(ProcessHandle.current().pid());
        assertThat(leases.instance(first.instanceId())).isEqualTo(first);
        assertThat(leases.lockInstance(second.instanceId())).isEqualTo(second);
    }
    @Test @Transactional("appTransactionManager")
    void roundTripsGpuHistoryAndFindsOnlyReleasedPendingAttempts() {
        var at=OffsetDateTime.parse("2026-12-24T08:00:00.123456+09:00");
        jdbc.update("INSERT INTO java_instance(instance_id,host_id,pid,process_started_at) VALUES('jvm','host',123,?)",at);
        var device=new Device("device","GPU",4096L,"ACTIVE",at,at,"0","0");
        leases.insertDevice(device);
        assertThat(leases.lockAvailable(java.util.List.of(new GpuDiscovery.Candidate("device","GPU",4096L)))).isEqualTo(device);
        runDao.insertRunRow(new RunRow("r","sv","a","RUNNING",null,at,null,at,at,"owner","owner","NATIVE"));
        var cpu=new ProcessorRunRow("p1","r","n1","pv","RUNNING","{}",null,null,at,at,"owner","owner",null);
        var waiting=new ProcessorRunRow("p2","r","n2","pv","WAITING","{}","jvm",at.plusHours(1),at,at,"owner","owner",null);
        runDao.insertProcessorRunRow(cpu);
        runDao.insertProcessorRunRow(waiting);
        assertThat(runDao.processors("r")).containsExactly(cpu,waiting);
        var legacy=new AttemptRow("cpu","p1",1,"RUNNING",null,"","",null,at,null,null,at,at,"owner","owner");
        runDao.insertAttemptRow(legacy);
        jdbc.update("UPDATE processor_run SET status='RUNNING',waiting_instance_id=NULL WHERE processor_run_id='p2'");
        var gpu=new GpuAttemptRow("host","jvm",at.plusSeconds(1),"LINUX","SYSTEMD",UUID.randomUUID().toString(),
                456L,at.plusSeconds(2),at.plusMinutes(5),at.plusMinutes(6),null,"work","r/gpu",null);
        var attempt=new AttemptRow("gpu","p2",1,"RUNNING",null,"","",null,at,null,gpu,at,at,"owner","owner");
        runDao.insertAttemptRow(attempt);
        assertThat(runDao.attempts("r")).containsExactly(legacy,attempt);
        var lease=new Lease("lease","host","device","gpu","jvm",4096L,"RUNNING",2L,at,
                at.plusMinutes(1),at.plusMinutes(30),null,null,at,at,"0","0");
        leases.insertLease(lease);
        assertThat(leases.leaseForAttempt("gpu")).isEqualTo(lease);
        assertThat(leases.lockLease("lease")).isEqualTo(lease);
        assertThat(leases.unreleasedLeases("device")).containsExactly(lease);
        assertThat(leases.unreleasedCount("jvm")).isOne();
        assertThatThrownBy(()->leases.insertLease(new Lease("other","host","device","gpu","jvm",4096L,
                "RESERVED",0L,null,at.plusMinutes(1),null,null,null,at,at,"0","0")))
                .isInstanceOf(DuplicateKeyException.class);
        assertThat(runDao.pendingReleasedGpuAttempts("work")).isEmpty();
        jdbc.update("UPDATE gpu_lease SET state='RELEASED',released_at=? WHERE lease_id='lease'",at.plusMinutes(7));
        assertThat(leases.unreleasedCount("jvm")).isZero();
        assertThat(runDao.pendingReleasedGpuAttempts("other")).isEmpty();
        assertThat(runDao.pendingReleasedGpuAttempts("work")).containsExactly(attempt);
        jdbc.update("UPDATE processor_run SET status='FINALIZING' WHERE processor_run_id='p2'");
        jdbc.update("UPDATE processor_attempt SET status='FINALIZING',execution_finished_at=? WHERE attempt_id='gpu'",at.plusMinutes(4));
        assertThat(runDao.processors("r").getLast().status()).isEqualTo("FINALIZING");
        var pending=runDao.pendingReleasedGpuAttempts("work").getFirst();
        assertThat(pending.status()).isEqualTo("FINALIZING");
        assertThat(pending.gpu().executionFinishedAt()).isEqualTo(at.plusMinutes(4));
        assertThat(pending.finishedAt()).isNull();
        jdbc.update("UPDATE processor_attempt SET status='SUCCEEDED' WHERE attempt_id='gpu'");
        assertThat(runDao.pendingReleasedGpuAttempts("work")).isEmpty();
    }
    @ParameterizedTest
    @ValueSource(strings={"valid","missing","corrupt"})
    void preparesGpuRequestFromCommittedInputs(String sourceState) throws Exception {
        jdbc.update("UPDATE processor_version SET gpu_required=TRUE WHERE processor_version_id='pv'");
        var at=OffsetDateTime.now();
        var owner=registry.current();
        var run=new RunRow("r","sv","a","RUNNING",null,at,null,at,at,"owner","owner","NATIVE");
        var processor=new ProcessorRunRow("pr","r","n1","pv","RUNNING","{\"prefix\":\"입력\"}",null,null,at,at,"owner","owner",null);
        var gpu=new GpuAttemptRow(owner.hostId(),owner.instanceId(),null,"LINUX","SYSTEMD",null,null,null,null,null,null,"work","r/"+sourceState,null);
        var attempt=new AttemptRow(sourceState,"pr",1,"RUNNING",null,"","",null,at,null,gpu,at,at,"owner","owner");
        var lease=new Lease("lease",owner.hostId(),"GPU-1",sourceState,owner.instanceId(),4096L,"STARTING",1L,
                at,at.plusMinutes(1),at.plusMinutes(10),null,null,at,at,"owner","owner");
        runDao.insertRunRow(run);
        runDao.insertProcessorRunRow(processor);
        runDao.insertAttemptRow(attempt);
        runDao.insertAttemptInputRow(new AttemptInputRow("binding",sourceState,"pi",input,at,at,"owner","owner"));
        var directory=ROOT.resolve("work").resolve(gpu.workRelativePath());
        var request=directory.resolve("request.json");
        if (!"valid".equals(sourceState)) {
            if ("missing".equals(sourceState))
                jdbc.update("UPDATE artifact_file SET relative_path='missing/file' WHERE artifact_id=?",input);
            else
                jdbc.update("UPDATE artifact_file SET checksum=? WHERE artifact_id=?","0".repeat(64),input);
        }
        preparation.prepare(run,processor,attempt,lease);
        var body=json.readTree(request.toFile());
        assertThat(directory.resolve("plugin_supervisor.py")).isRegularFile();
        assertThat(directory.resolve("launch.ready")).isRegularFile();
        assertThat(body.at("/inputs/in/artifactId").asText()).isEqualTo(input);
        var original=Path.of(body.at("/inputs/in/files/0/path").asText());
        var relative=jdbc.queryForObject("SELECT relative_path FROM artifact_file WHERE artifact_id=?",String.class,input);
        assertThat(original).isEqualTo(ROOT.resolve("artifacts").toRealPath().resolve(relative));
        assertThat(directory.resolve("inputs")).doesNotExist();
        if ("missing".equals(sourceState)) assertThat(original).doesNotExist();
        else assertThat(Files.readString(original)).isEqualTo("hello stage");
        assertThat(directory.resolve(body.at("/outputs/out").asText())).isDirectory();
        assertThat(body.at("/parameters/prefix").asText()).isEqualTo("입력");
        assertThat(body.at("/gpu/deviceUuid").asText()).isEqualTo("GPU-1");
        assertThat(body.at("/gpu/reservedMiB").asLong()).isEqualTo(4096L);
        assertThat(body.at("/execution/logging/maxTotalSizeMiB").isNull()).isTrue();
        assertThat(body.toString()).doesNotContain("owner","workspaceId");
    }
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
    @ParameterizedTest
    @ValueSource(strings={"stage:execution:run", "stage:execution:read"})
    void admissionRequiresBothRunAndReadPermissions(String permission)throws Exception {
        revoke(permission);
        mvc.perform(post("/api/stages/s/versions/sv/runs").contentType("application/json").content(request())
                .header("Authorization",bearer("owner"))).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stage_run",Integer.class)).isZero();
    }
    @ParameterizedTest
    @ValueSource(strings={"stage:execution:run", "stage:execution:read"})
    void nextProcessorDoesNotStartAfterPermissionIsRevoked(String permission)throws Exception {
        doAnswer(invocation->{
            java.util.Map<String,Object> update=invocation.getArgument(0);
            invocation.callRealMethod();
            if("SUCCEEDED".equals(update.get("status")))revoke(permission);
            return null;
        }).when(runDao).processorStatus(any());

        var accepted=mvc.perform(post("/api/stages/s/versions/sv/runs").contentType("application/json").content(request())
                .header("Authorization",bearer("owner"))).andExpect(status().isAccepted()).andReturn().getResponse();
        awaitRun(json.readTree(accepted.getContentAsString()).at("/run/runId").asText());
        assertThat(jdbc.queryForMap("SELECT status,error FROM stage_run"))
                .containsEntry("status","FAILED").containsEntry("error","PERMISSION_DENIED");
        assertThat(jdbc.queryForList("SELECT status FROM processor_run ORDER BY processor_node_id",String.class))
                .containsExactly("SUCCEEDED","FAILED");
        assertThat(jdbc.queryForList("SELECT status FROM processor_attempt",String.class)).containsExactly("SUCCEEDED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processor_attempt_output",Integer.class)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stage_run_output",Integer.class)).isZero();
    }
    @Test void outputIsNotPublishedAfterPermissionIsRevokedDuringExecution()throws Exception {
        doAnswer(invocation->{
            var result=invocation.callRealMethod();
            revoke("pipeline:artifact:create");
            return result;
        }).when(runner).run(any(),any(),any());

        var result=execute(request());
        assertThat(result.at("/run/status").asText()).isEqualTo("FAILED");
        assertThat(result.at("/attempts/0/error").asText()).isEqualTo("PERMISSION_DENIED");
        assertThat(result.get("attemptOutputs")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM artifact",Integer.class)).isOne();
    }
    private void revoke(String permission) {
        jdbc.update("DELETE FROM auth_role_permission WHERE role_code='executor' AND permission_code=?",permission);
    }
    @Test void executesForksInParallelAndJoinsOnlyAfterBothLongerBranchesCommit()throws Exception{
        var barrier=ROOT.resolve("barrier-"+UUID.randomUUID());Files.createDirectories(barrier);entry("fork.py");
        jdbc.update("DELETE FROM stage_processor_edge");jdbc.update("DELETE FROM stage_input_binding");jdbc.update("DELETE FROM stage_output");jdbc.update("DELETE FROM stage_processor_node");
        jdbc.update("INSERT INTO processor_input(processor_input_id,processor_version_id,port_name,required) VALUES('right','pv','right',FALSE)");
        jdbc.update("INSERT INTO processor_output(processor_output_id,processor_version_id,port_name,constraints_json) VALUES('aux','pv','aux','{\"required\":false}')");
        for(var key:new String[]{"A","B","C","E","F","D"}){
            var parameters=json.createObjectNode().put("node",key).put("barrier",barrier.toString()).toString();
            jdbc.update("INSERT INTO stage_processor_node(processor_node_id,stage_version_id,client_key,processor_version_id,label,position_x,position_y,parameters_json) VALUES(?,'sv',?,'pv',?,0,0,?)",key,key,key,parameters);
        }
        jdbc.update("INSERT INTO stage_input_binding(binding_id,stage_input_id,target_processor_node_id,target_processor_input_id) VALUES('b','si','A','pi')");
        int number=0;for(var link:new String[][]{{"A","B"},{"A","C"},{"B","E"},{"C","F"},{"E","D"},{"F","D"}})
            jdbc.update("INSERT INTO stage_processor_edge(edge_id,stage_version_id,source_processor_node_id,source_processor_output_id,target_processor_node_id,target_processor_input_id) VALUES(?,'sv',?,'po',?,?)","edge"+(number++),link[0],link[1],link[0].equals("F")?"right":"pi");
        jdbc.update("INSERT INTO stage_output(stage_output_id,stage_version_id,output_name,source_processor_node_id,source_processor_output_id,position_x,position_y) VALUES('so','sv','result','D','po',0,0)");
        jdbc.update("INSERT INTO stage_processor_edge(edge_id,stage_version_id,source_processor_node_id,source_processor_output_id,target_processor_node_id,target_processor_input_id) VALUES('extra','sv','A','aux','C','right')");
        jdbc.update("INSERT INTO stage_output(stage_output_id,stage_version_id,output_name,source_processor_node_id,source_processor_output_id,position_x,position_y) VALUES('so2','sv','summary','D','aux',0,100)");
        var result=execute(request());
        assertThat(result.at("/run/status").asText()).as(result.toString()).isEqualTo("SUCCEEDED");
        assertThat(result.get("attempts").size()).isEqualTo(6);
        var runId=result.at("/run/runId").asText();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(DISTINCT e.edge_id) FROM stage_processor_edge e
                JOIN processor_run src ON src.processor_node_id=e.source_processor_node_id
                JOIN processor_attempt a ON a.processor_run_id=src.processor_run_id AND a.status='SUCCEEDED'
                JOIN processor_attempt_output o ON o.attempt_id=a.attempt_id AND o.processor_output_id=e.source_processor_output_id
                JOIN processor_run dst ON dst.processor_node_id=e.target_processor_node_id AND dst.run_id=src.run_id
                JOIN processor_attempt b ON b.processor_run_id=dst.processor_run_id AND b.status='SUCCEEDED'
                JOIN processor_attempt_input i ON i.attempt_id=b.attempt_id AND i.processor_input_id=e.target_processor_input_id
                JOIN artifact art ON art.artifact_id=o.artifact_id AND art.status='AVAILABLE'
                WHERE src.run_id=? AND i.artifact_id=o.artifact_id
                """,Integer.class,runId)).isEqualTo(7);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processor_attempt_input",Integer.class)).isEqualTo(8);
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT artifact_id) FROM processor_attempt_output",Integer.class)).isEqualTo(8);
        var outputs=jdbc.queryForList("""
                SELECT s.output_name, r.artifact_id FROM stage_run_output r
                JOIN stage_output s ON s.stage_output_id=r.stage_output_id
                JOIN processor_run p ON p.run_id=r.run_id AND p.processor_node_id=s.source_processor_node_id
                JOIN processor_attempt a ON a.processor_run_id=p.processor_run_id
                JOIN processor_attempt_output o ON o.attempt_id=a.attempt_id AND o.processor_output_id=s.source_processor_output_id
                WHERE r.run_id=? AND r.artifact_id=o.artifact_id
                """,runId);
        assertThat(outputs).hasSize(2);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated("owner",null,java.util.List.of()));
        for(var output:outputs){
            var id=(String)output.get("artifact_id");
            var files=artifacts.files(id);
            assertThat(files).hasSize(1);
            try(var stream=artifacts.content(id,files.getFirst().fileId()).contents()){
                var prefix="summary".equals(output.get("output_name"))?"D:":"";
                assertThat(new String(stream.readAllBytes())).isEqualTo(prefix+"hello stage-A-B-E-D|hello stage-A-C|A:hello stage-A-F");
            }
        }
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
    @Test void requiresCompletedArtifactAtStageBoundary()throws Exception{
        jdbc.update("INSERT INTO dataset(dataset_id,name,workspace_id,created_by) VALUES('d','Dataset','a','owner')");
        mvc.perform(multipart("/api/datasets/d/files").file(new org.springframework.mock.web.MockMultipartFile("file","old.txt","text/plain","fixed bytes".getBytes())).header("Authorization",bearer("owner"))).andExpect(status().isCreated());
        var response=mvc.perform(post("/api/datasets/d/versions").contentType("application/json").content("{}").header("Authorization",bearer("owner"))).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var version=json.readTree(response).get("versionId").asText();
        mvc.perform(post("/api/stages/s/versions/sv/runs").contentType("application/json")
                .content("{\"inputs\":{\"source\":{\"datasetId\":\"d\",\"versionId\":\""+version+"\"}}}")
                .header("Authorization",bearer("owner"))).andExpect(status().isBadRequest());
    }
}
