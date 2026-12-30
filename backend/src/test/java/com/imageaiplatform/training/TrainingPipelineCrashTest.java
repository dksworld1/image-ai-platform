package com.imageaiplatform.training;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestContextManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 GPU와 로컬 PyTorch 이미지가 필요한 JVM 강제 종료 검증. */
@EnabledIfSystemProperty(named="dockerIT",matches="true")
class TrainingPipelineCrashTest {
    @Test void resumesSecondProcessorAndCompletesTraining() throws Exception {
        var id=UUID.randomUUID().toString();
        var root=Files.createDirectories(Path.of(System.getProperty("trainingITDir","target"),"chain-"+id).toAbsolutePath());
        var db=Path.of("target","chain-db-"+id).toAbsolutePath();
        System.out.println("Crash test: "+root);
        var first=worker(root,db,"start");
        try {
            await(root.resolve("ready"),first,root.resolve("start.log"));
        } finally {
            first.destroyForcibly().waitFor();
        }
        var container=Files.readString(root.resolve("container"));
        var inspect=new ProcessBuilder("docker","inspect","--format","{{.State.Running}}",container).start();
        assertThat(new String(inspect.getInputStream().readAllBytes()).strip()).isEqualTo("true");
        assertThat(inspect.waitFor()).isZero();
        System.out.println("Killed JVM "+first.pid()+", surviving container "+container);
        var second=worker(root,db,"recover");
        try {
            assertThat(second.waitFor(210,TimeUnit.SECONDS)).as("Recovery timed out").isTrue();
            assertThat(second.exitValue()).as(root.resolve("recover.log").toString()).isZero();
        } finally {
            if(second.isAlive())second.destroyForcibly().waitFor();
        }
    }

    private Process worker(Path root,Path db,String phase)throws Exception {
        return new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                "-cp",System.getProperty("java.class.path"),"-DtrainingCrashRoot="+root,"-DtrainingCrashDb="+db,
                TrainingPipelineCrashTest.class.getName(),phase)
                .redirectErrorStream(true).redirectOutput(root.resolve(phase+".log").toFile()).start();
    }

    private static void await(Path marker,Process child,Path log)throws Exception {
        for(int i=0;i<1500 && child.isAlive() && !Files.exists(marker);i++)Thread.sleep(100);
        assertThat(child.isAlive() && Files.exists(marker)).as(log.toString()).isTrue();
    }

    public static void main(String[] args) {
        try {
            var fixture=new ModelTrainingTest();
            new TestContextManager(ModelTrainingTest.class).prepareTestInstance(fixture);
            if("start".equals(args[0]))start(fixture);
            else recover(new JdbcTemplate(fixture.source),fixture.instances.current().instanceId());
            System.exit(0);
        } catch(Throwable failure) {
            failure.printStackTrace();
            System.exit(1);
        }
    }

    private static final Path root=Path.of(System.getProperty("trainingCrashRoot","target"));
    private static final String attempts="""
            SELECT s.stage_node_id,p.processor_node_id,p.status,a.attempt_id,a.container_id,a.container_cleanup_reason,
                   a.status AS attempt_status,l.state,l.released_at,s.run_id,s.execution_owner_instance_id
            FROM stage_run s JOIN processor_run p ON p.run_id=s.run_id
            LEFT JOIN processor_attempt a ON a.processor_run_id=p.processor_run_id
            LEFT JOIN gpu_lease l ON l.attempt_id=a.attempt_id
            """;

    private static void start(ModelTrainingTest t)throws Exception {
        t.setup();
        var db=t.jdbc;
        Files.writeString(ModelTrainingTest.ROOT.resolve("gpu_chain.py"),"""
                import torch, time
                from pathlib import Path
                def run(inputs, parameters, work_directory):
                    assert torch.cuda.device_count() == 1
                    assert inputs['labels']
                    source = inputs['images']
                    count = 0 if len(source)==2 else int(Path(source[0]['path']).read_text())
                    value = torch.tensor([count], device='cuda:0')
                    Path('entered').touch(exist_ok=False)
                    if count == 2:
                        deadline = time.monotonic()+150
                        while not Path('continue').exists():
                            if time.monotonic()>deadline: raise TimeoutError('restart')
                            time.sleep(.1)
                    out = Path('outputs/model/model.txt')
                    out.write_text(str((value+1).item()))
                    print(torch.cuda.get_device_name(), count+1)
                    return {'model':[{'path':out.as_posix()}]}
                """);
        db.update("UPDATE processor_version SET gpu_required=TRUE,entry_point='gpu_chain.py',runtime_ref='pytorch:torch251-cu124-v1' WHERE processor_version_id='pv'");
        db.update("UPDATE stage_processor_node SET parameters_json='{}' WHERE processor_node_id='node'");
        db.update("INSERT INTO stage_version(stage_version_id,stage_id,version_no,status,revision,viewport_x,viewport_y,viewport_zoom) VALUES('mid','s',2,'PUBLISHED',1,0,0,1)");
        db.update("INSERT INTO stage_input(stage_input_id,stage_version_id,input_name,position_x,position_y) VALUES('mi','mid','images',0,0),('ml','mid','labels',0,1)");
        for(String key:new String[]{"B1","B2","B3"}) {
            db.update("INSERT INTO stage_processor_node(processor_node_id,stage_version_id,client_key,processor_version_id,label,position_x,position_y,parameters_json) VALUES(?,'mid',?,'pv',?,0,0,'{}')",key,key,key);
            db.update("INSERT INTO stage_input_binding(binding_id,stage_input_id,target_processor_node_id,target_processor_input_id) VALUES(?,'ml',?,'labels')","l"+key,key);
        }
        db.update("INSERT INTO stage_input_binding(binding_id,stage_input_id,target_processor_node_id,target_processor_input_id) VALUES('mi','mi','B1','images')");
        db.update("INSERT INTO stage_processor_edge(edge_id,stage_version_id,source_processor_node_id,source_processor_output_id,target_processor_node_id,target_processor_input_id) VALUES('12','mid','B1','model','B2','images'),('23','mid','B2','model','B3','images')");
        db.update("INSERT INTO stage_output(stage_output_id,stage_version_id,output_name,source_processor_node_id,source_processor_output_id,position_x,position_y) VALUES('mo','mid','model','B3','model',0,0)");
        db.update("INSERT INTO pipeline(pipeline_id,workspace_id,name) VALUES('pipe','space','Crash')");
        db.update("INSERT INTO pipeline_version(pipeline_version_id,pipeline_id,version_no,status,revision,viewport_x,viewport_y,viewport_zoom) VALUES('v','pipe',1,'PUBLISHED',1,0,0,1)");
        db.update("INSERT INTO pipeline_input(pipeline_input_id,pipeline_version_id,input_name,position_x,position_y) VALUES('i','v','images',0,0),('l','v','labels',0,1)");
        for(String key:new String[]{"A","B","C"}) {
            db.update("INSERT INTO pipeline_stage_node(stage_node_id,pipeline_version_id,client_key,stage_version_id,label,position_x,position_y) VALUES(?,'v',?,?,?,0,0)",key,key,key.equals("B")?"mid":"sv",key);
            db.update("INSERT INTO pipeline_input_binding(binding_id,pipeline_input_id,target_stage_node_id,target_stage_input_id) VALUES(?,'l',?,?)",key,key,key.equals("B")?"ml":"sl");
        }
        db.update("INSERT INTO pipeline_input_binding(binding_id,pipeline_input_id,target_stage_node_id,target_stage_input_id) VALUES('input','i','A','si')");
        db.update("INSERT INTO pipeline_stage_edge(edge_id,pipeline_version_id,source_stage_node_id,source_stage_output_id,target_stage_node_id,target_stage_input_id) VALUES('AB','v','A','so','B','mi'),('BC','v','B','mo','C','si')");
        db.update("INSERT INTO pipeline_output(pipeline_output_id,pipeline_version_id,output_name,source_stage_node_id,source_stage_output_id,position_x,position_y) VALUES('out','v','model','C','so',0,0)");
        var request="""
            {"workspaceId":"space","name":"Crash","pipelineVersionId":"v","useGpu":true,"inputs":{
            "images":{"source":"dataset","datasetId":"d","versionId":"%s","kind":"images"},
            "labels":{"source":"labels","datasetId":"d","versionId":"%s","labelVersionId":"%s"}}}
            """.formatted(t.version,t.version,t.label);
        t.mvc.perform(post("/api/model-training/runs").header("Authorization",t.token("owner")).contentType("application/json").content(request))
                .andExpect(status().isAccepted());
        for(int i=0;i<300;i++) {
            var rows=db.queryForList(attempts+" WHERE p.processor_node_id='B2' AND l.state='RUNNING'");
            if(!rows.isEmpty()) {
                var row=rows.getFirst();
                var path=ModelTrainingTest.ROOT.resolve("runs").resolve(row.get("run_id").toString()).resolve(row.get("attempt_id").toString());
                if(Files.exists(path.resolve("entered"))) {
                    assertThat(db.queryForObject("SELECT status FROM processor_run WHERE processor_node_id='B3'",String.class)).isEqualTo("WAITING");
                    Files.writeString(root.resolve("work"),path.toString());
                    Files.writeString(root.resolve("container"),row.get("container_id").toString());
                    Files.writeString(root.resolve("pipeline"),db.queryForObject("SELECT pipeline_run_id FROM pipeline_run",String.class));
                    Files.writeString(root.resolve("b1"),db.queryForObject("SELECT attempt_id FROM processor_attempt a JOIN processor_run p ON p.processor_run_id=a.processor_run_id WHERE p.processor_node_id='B1'",String.class));
                    System.out.println(db.queryForList(attempts));
                    Files.createFile(root.resolve("ready"));
                    Thread.sleep(180000);
                    throw new AssertionError("JVM was not terminated");
                }
            }
            if("FAILED".equals(db.queryForObject("SELECT status FROM model_training_run",String.class)))break;
            Thread.sleep(400);
        }
        throw new AssertionError(db.queryForList(attempts)+" "+db.queryForList("SELECT status,error FROM model_training_run")+" "+db.queryForList("SELECT error FROM processor_attempt"));
    }

    private static void recover(JdbcTemplate db,String owner)throws Exception {
        var path=Path.of(Files.readString(root.resolve("work")));
        var pipeline=Files.readString(root.resolve("pipeline"));
        var stage=path.getParent().getFileName().toString();
        for(int i=0;i<100 && !owner.equals(db.queryForObject("SELECT execution_owner_instance_id FROM stage_run WHERE run_id=?",String.class,stage));i++)Thread.sleep(300);
        assertThat(db.queryForObject("SELECT execution_owner_instance_id FROM stage_run WHERE run_id=?",String.class,stage)).isEqualTo(owner);
        Files.createFile(path.resolve("continue"));
        for(int i=0;i<300;i++) {
            if(!"RUNNING".equals(db.queryForObject("SELECT status FROM model_training_run",String.class))
                    && db.queryForObject("SELECT COUNT(*) FROM processor_attempt WHERE container_cleaned_at IS NULL",Integer.class)==0)break;
            Thread.sleep(400);
        }
        System.out.println(db.queryForList(attempts));
        System.out.println(db.queryForList("SELECT run_id,status,error,pipeline_run_id FROM model_training_run"));
        assertThat(db.queryForObject("SELECT pipeline_run_id FROM model_training_run WHERE status='SUCCEEDED'",String.class)).isEqualTo(pipeline);
        assertThat(db.queryForObject("SELECT pipeline_run_id FROM pipeline_run WHERE status='SUCCEEDED'",String.class)).isEqualTo(pipeline);
        assertThat(db.queryForList("SELECT stage_node_id FROM stage_run WHERE status='SUCCEEDED' AND pipeline_run_id=?",String.class,pipeline)).containsExactlyInAnyOrder("A","B","C");
        assertThat(db.queryForList(attempts)).hasSize(5).allSatisfy(row->{
            assertThat(row.get("status")).isEqualTo("SUCCEEDED");
            assertThat(row.get("attempt_status")).isEqualTo("SUCCEEDED");
            assertThat(row.get("state")).isEqualTo("RELEASED");
            assertThat(row.get("released_at")).isNotNull();
            assertThat(row.get("container_cleanup_reason")).isEqualTo("REMOVED");
        });
        assertThat(db.queryForObject("SELECT container_id FROM processor_attempt WHERE attempt_id=?",String.class,path.getFileName().toString())).isEqualTo(Files.readString(root.resolve("container")));
        assertThat(db.queryForObject("SELECT COUNT(*) FROM processor_attempt WHERE attempt_id=?",Integer.class,Files.readString(root.resolve("b1")))).isOne();
        assertThat(db.queryForObject("SELECT COUNT(DISTINCT artifact_id) FROM processor_attempt_output",Integer.class)).isEqualTo(5);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM processor_attempt_output",Integer.class)).isEqualTo(5);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM processor_attempt_input i JOIN processor_attempt_output o ON o.artifact_id=i.artifact_id",Integer.class)).isEqualTo(4);
        var last=db.queryForMap(attempts+" WHERE s.stage_node_id='C'");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM pipeline_run_output o JOIN processor_attempt_output a ON o.artifact_id=a.artifact_id WHERE a.attempt_id=?",Integer.class,last.get("attempt_id"))).isOne();
        assertThat(Files.readString(ModelTrainingTest.ROOT.resolve("runs/"+last.get("run_id")+"/"+last.get("attempt_id")+"/outputs/model/model.txt"))).isEqualTo("5");
    }
}
