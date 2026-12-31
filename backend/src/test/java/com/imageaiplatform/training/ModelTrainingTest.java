package com.imageaiplatform.training;

import com.imageaiplatform.TestPython;
import com.imageaiplatform.auth.service.JwtTokenService;
import com.imageaiplatform.stage.service.JavaInstanceRegistry;
import com.imageaiplatform.training.dao.ModelTrainingDao;
import com.imageaiplatform.training.domain.ModelTraining.Run;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.Filter;
import java.nio.file.*;
import java.time.OffsetDateTime;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"datasource.app.url=jdbc:h2:mem:model-training;DB_CLOSE_DELAY=-1","datasource.audit.url=jdbc:h2:mem:model-training-audit;DB_CLOSE_DELAY=-1","datasource.catalog.url=jdbc:h2:mem:model-training-catalog;DB_CLOSE_DELAY=-1","datasource.archive.url=jdbc:h2:mem:model-training-archive;DB_CLOSE_DELAY=-1","app.training.max-concurrent-runs=1","app.stage-execution.recovery-interval=PT0.3S"})
@ActiveProfiles("test")
class ModelTrainingTest {
    static final Path ROOT=Path.of(System.getProperty("trainingCrashRoot","target/model-training-"+UUID.randomUUID())).toAbsolutePath().resolve("training-test");
    @DynamicPropertySource static void settings(DynamicPropertyRegistry r)throws Exception{
        Files.createDirectories(ROOT);
        Files.writeString(ROOT.resolve("train.py"),"""
            import csv,json,time
            from pathlib import Path
            def run(inputs, parameters, work_directory):
                barrier=Path(parameters['barrier']);(barrier/'started').write_text('ready')
                deadline=time.monotonic()+8
                while not (barrier/'release').exists():
                    if time.monotonic()>deadline: raise ValueError('test barrier timeout')
                    time.sleep(.02)
                assert len(inputs['images']) == 2
                assert {item['internalName'] for item in inputs['images']} == {'a.png','b.png'}
                files={item['internalName']:item['path'] for item in inputs['labels']}
                snapshot=json.loads(Path(files['labels.json']).read_text())
                rows=list(csv.DictReader(Path(files['labels.csv']).open(newline='')))
                assert len(rows)==2 and {row['image_path'] for row in rows} == {'a.png','b.png'}
                assert all(row['label']=='old,label' for row in rows)
                assert all(image['labels'][0]['name']=='old,label' for image in snapshot['images'])
                path=Path('outputs/model/model.json');path.write_text(json.dumps(snapshot))
                print('training stage executed')
                return {'model':[{'path':path.as_posix()}]}
            """);
        Files.writeString(ROOT.resolve("fail.py"),"def run(inputs,parameters,work_directory):\n    raise ValueError('training fixture failed')\n");
        r.add("app.stage-execution.plugin-root",()->ROOT.getParent().toString());
        r.add("app.stage-execution.runtimes[0].runtime-ref",()->"python");
        r.add("app.stage-execution.runtimes[0].executable", TestPython::executable);
        r.add("app.stage-execution.work-directory",()->ROOT.resolve("runs").toString());
        if(System.getProperty("trainingCrashRoot")!=null) {
            r.add("datasource.app.url",()->"jdbc:h2:file:"+System.getProperty("trainingCrashDb")+";WRITE_DELAY=0;LOCK_TIMEOUT=15000");
            r.add("app.stage-execution.execution-mode",()->"docker");
            r.add("app.stage-execution.timeout",()->"PT3M");
            r.add("app.stage-execution.recovery-interval",()->"PT3S");
        } else {
            r.add("app.stage-execution.timeout",()->"PT10S");
            r.add("app.stage-execution.recovery-interval",()->"PT1H");
        }
        r.add("app.storage.artifacts.roots[work]",()->ROOT.resolve("runs").toString());
        r.add("app.storage.artifacts.roots[local]",()->ROOT.resolve("artifacts").toString());r.add("app.storage.images.directory",()->ROOT.resolve("images").toString());r.add("app.storage.files.directory",()->ROOT.resolve("files").toString());
    }
    @Autowired WebApplicationContext context;@Autowired @Qualifier("springSecurityFilterChain") Filter security;
    @Autowired @Qualifier("appDataSource") DataSource source;@Autowired JwtTokenService tokens;
    @Autowired ModelTrainingDao training;@Autowired JavaInstanceRegistry instances;
    @Autowired com.imageaiplatform.stage.dao.GpuLeaseDao leases;
    @Autowired com.imageaiplatform.stage.service.DatasetInputArtifactService datasetArtifacts;
    @Autowired com.imageaiplatform.dataset.service.LabelArtifactService labelArtifacts;
    @Autowired com.imageaiplatform.training.service.ModelTrainingService trainingService;
    JdbcTemplate jdbc;MockMvc mvc;ObjectMapper json=new ObjectMapper();String version,label,otherLabel,imagesJson;Path barrier;
    String token(String user){return "Bearer "+tokens.issue(user).value();}
    @BeforeEach void setup()throws Exception{
        jdbc=new JdbcTemplate(source);mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
        for(var table:new String[]{"model_training_run_input","model_training_run","pipeline_run_output","pipeline_run_input","stage_run_output","artifact_provenance","processor_attempt_output","processor_attempt_input","processor_attempt","processor_run","stage_run_input","stage_run","pipeline_run","pipeline_input_binding","pipeline_stage_edge","pipeline_output","pipeline_stage_node","pipeline_input","pipeline_version","pipeline","stage_input_binding","stage_processor_edge","stage_output","stage_processor_node","stage_input","stage_version","stage","processor_input","processor_output","processor_version","processor","dataset_image_label","dataset_label_image","dataset_label_definition","dataset_label_version","dataset_label_set","dataset_version_draft","dataset_version_file","dataset_version_image","dataset_version","dataset_file_history","dataset_file","dataset_image_history","dataset_image","dataset","artifact_file","artifact","workspace_member","workspace","auth_user_role","auth_role_permission","auth_role","auth_user"})jdbc.update("DELETE FROM "+table);
        jdbc.update("INSERT INTO auth_role(role_code,display_name) VALUES('all','All')");jdbc.update("INSERT INTO auth_role_permission(role_code,permission_code) SELECT 'all',permission_code FROM auth_permission");
        for(var user:List.of("owner","outsider","unprivileged")){
            jdbc.update("INSERT INTO auth_user(user_key,user_id,username,password_hash) VALUES(?,?,?,'unused')",user,user,user);
            if(!user.equals("unprivileged"))jdbc.update("INSERT INTO auth_user_role(user_key,role_code) VALUES(?,'all')",user);
        }
        jdbc.update("INSERT INTO workspace(workspace_id,name,owner_user_key) VALUES('space','Space','owner'),('other','Other','outsider')");
        jdbc.update("INSERT INTO workspace_member(workspace_id,user_key,role_code,status,joined_at) VALUES('space','owner','ADMIN','ACTIVE',CURRENT_TIMESTAMP),('space','unprivileged','MEMBER','ACTIVE',CURRENT_TIMESTAMP),('other','outsider','ADMIN','ACTIVE',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO dataset(dataset_id,name,workspace_id,created_by) VALUES('d','Images','space','owner')");
        for(var name:List.of("a.png","b.png"))mvc.perform(multipart("/api/datasets/d/images").file(new MockMultipartFile("file",name,"image/png",image())).header("Authorization",token("owner"))).andExpect(status().isCreated());
        mvc.perform(multipart("/api/datasets/d/files").file(new MockMultipartFile("file","not-image.csv","text/csv","ignored".getBytes())).header("Authorization",token("owner"))).andExpect(status().isCreated());
        version=createVersion();
        var entries=json.readTree(mvc.perform(get("/api/datasets/d/versions/"+version+"/entries").header("Authorization",token("owner"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        var images=json.createArrayNode();for(var entry:entries)if(entry.get("kind").asText().equals("images"))images.addObject().put("imageId",entry.get("entryId").asText()).put("attributesJson","{\"wafer\":1}").putArray("labels").addObject().put("name","old,label").put("attributesJson","{\"verified\":true}");imagesJson=images.toString();
        label=createLabel(version,imagesJson);otherLabel=createLabel(createVersion(),imagesJson);
        barrier=ROOT.resolve("barrier-"+UUID.randomUUID());Files.createDirectory(barrier);
        jdbc.update("INSERT INTO processor(processor_id,workspace_id,name) VALUES('p','space','Training')");
        jdbc.update("INSERT INTO processor_version(processor_version_id,processor_id,version_no,status,execution_type,code_ref,entry_point,runtime_ref,contract_version,parameter_defaults_json) VALUES('pv','p',1,'PUBLISHED','PYTHON_SCRIPT','training-test','train.py','python','2','{}')");
        jdbc.update("INSERT INTO processor_input(processor_input_id,processor_version_id,port_name,required) VALUES('images','pv','images',TRUE),('labels','pv','labels',TRUE)");jdbc.update("INSERT INTO processor_output(processor_output_id,processor_version_id,port_name) VALUES('model','pv','model')");
        jdbc.update("INSERT INTO stage(stage_id,workspace_id,name,created_by) VALUES('s','space','Training stage','owner')");jdbc.update("INSERT INTO stage_version(stage_version_id,stage_id,version_no,status,revision,viewport_x,viewport_y,viewport_zoom) VALUES('sv','s',1,'PUBLISHED',1,0,0,1)");
        jdbc.update("INSERT INTO stage_processor_node(processor_node_id,stage_version_id,client_key,processor_version_id,label,position_x,position_y,parameters_json) VALUES('node','sv','train','pv','Training',0,0,?)",json.createObjectNode().put("barrier",barrier.toString()).toString());
        jdbc.update("INSERT INTO stage_input(stage_input_id,stage_version_id,input_name,position_x,position_y) VALUES('si','sv','images',0,0),('sl','sv','labels',0,150)");
        jdbc.update("INSERT INTO stage_input_binding(binding_id,stage_input_id,target_processor_node_id,target_processor_input_id) VALUES('bi','si','node','images'),('bl','sl','node','labels')");
        jdbc.update("INSERT INTO stage_output(stage_output_id,stage_version_id,output_name,source_processor_node_id,source_processor_output_id,position_x,position_y) VALUES('so','sv','model','node','model',400,0)");
    }
    @AfterEach void finish()throws Exception{
        if(barrier!=null)Files.writeString(barrier.resolve("release"),"ready");
        if(jdbc!=null){long deadline=System.nanoTime()+12_000_000_000L;while(jdbc.queryForObject("SELECT COUNT(*) FROM model_training_run WHERE status IN ('QUEUED','RUNNING')",Integer.class)>0&&System.nanoTime()<deadline)Thread.sleep(30);}
    }
    byte[] image()throws Exception{var image=new java.awt.image.BufferedImage(4,4,java.awt.image.BufferedImage.TYPE_INT_RGB);var out=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(image,"png",out);return out.toByteArray();}
    String createVersion()throws Exception{return json.readTree(mvc.perform(post("/api/datasets/d/versions").header("Authorization",token("owner")).contentType("application/json").content("{}")).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("versionId").asText();}
    String createLabel(String v,String images)throws Exception{return json.readTree(mvc.perform(post("/api/datasets/d/versions/"+v+"/label-versions").header("Authorization",token("owner")).contentType("application/json").content("{\"name\":\"Labels\",\"labels\":[\"old,label\"],\"images\":"+images+"}")).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("labelVersionId").asText();}
    String body(String labelId){return "{\"workspaceId\":\"space\",\"name\":\"Learning\",\"datasetId\":\"d\",\"datasetVersionId\":\""+version+"\",\"labelVersionId\":\""+labelId+"\",\"stageVersionId\":\"sv\"}";}
    JsonNode start()throws Exception{return json.readTree(mvc.perform(post("/api/model-training/runs").header("Authorization",token("owner")).contentType("application/json").content(body(label))).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());}
    JsonNode detail(String id)throws Exception{return json.readTree(mvc.perform(get("/api/model-training/runs/"+id).header("Authorization",token("owner"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());}
    JsonNode lineage(String id) throws Exception {
        return json.readTree(mvc.perform(get("/api/model-training/runs/"+id+"/lineage").header("Authorization",token("owner")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    @Test void tracesIntermediateArtifactBetweenActualAttempts() throws Exception {
        Files.writeString(ROOT.resolve("export.py"),"""
            from pathlib import Path
            def run(inputs, parameters, work_directory):
                path=Path('outputs/model/export.json')
                path.write_bytes(Path(inputs['base'][0]['path']).read_bytes())
                return {'model':[{'path':path.as_posix()}]}
            """);
        jdbc.update("INSERT INTO processor(processor_id,workspace_id,name) VALUES('export','space','Export')");
        jdbc.update("INSERT INTO processor_version(processor_version_id,processor_id,version_no,status,execution_type,code_ref,entry_point,runtime_ref,contract_version,parameter_defaults_json) VALUES('ev','export',1,'PUBLISHED','PYTHON_SCRIPT','training-test','export.py','python','2','{}')");
        jdbc.update("INSERT INTO processor_input(processor_input_id,processor_version_id,port_name,required) VALUES('base','ev','base',TRUE)");
        jdbc.update("INSERT INTO processor_output(processor_output_id,processor_version_id,port_name) VALUES('exported','ev','model')");
        jdbc.update("INSERT INTO stage_processor_node(processor_node_id,stage_version_id,client_key,processor_version_id,label,position_x,position_y,parameters_json) VALUES('exportNode','sv','export','ev','Model export',400,0,'{}')");
        jdbc.update("INSERT INTO stage_processor_edge(edge_id,stage_version_id,source_processor_node_id,source_processor_output_id,target_processor_node_id,target_processor_input_id) VALUES('edge','sv','node','model','exportNode','base')");
        jdbc.update("UPDATE stage_output SET source_processor_node_id='exportNode',source_processor_output_id='exported' WHERE stage_output_id='so'");
        Files.writeString(barrier.resolve("release"),"ready");
        var id=start().at("/run/runId").asText();
        var completed=completed(id);
        assertThat(completed.at("/item/run/status").asText()).as(completed.toString()).isEqualTo("SUCCEEDED");
        var trace=lineage(id);
        assertThat(trace.at("/pipeline/runId")).isEqualTo(completed.at("/item/run/pipelineRunId"));
        assertThat(trace.at("/pipeline/pipelineId").asText()).isEqualTo(jdbc.queryForObject("SELECT pipeline_id FROM pipeline",String.class));
        assertThat(trace.at("/stages/0/stageId").asText()).isEqualTo("s");
        assertThat(trace.at("/stages/0/runId")).isEqualTo(completed.at("/item/run/stageRunId"));
        assertThat(trace.at("/processors/0/processorId").asText()).isEqualTo("p");
        assertThat(trace.at("/processors/1/name").asText()).isEqualTo("Export");
        assertThat(trace.at("/processors/1/runId")).isEqualTo(trace.at("/attempts/1/processorRunId"));
        var intermediate=jdbc.queryForObject("SELECT artifact_id FROM processor_attempt_output WHERE processor_output_id='model'",String.class);
        var owners=new HashSet<String>();
        for(var port:trace.get("ports"))if(intermediate.equals(port.get("artifactId").asText()))
            owners.add(port.get("ownerId").asText()+":"+port.get("portName").asText());
        assertThat(owners).containsExactlyInAnyOrder(trace.at("/attempts/0/attemptId").asText()+":model",trace.at("/attempts/1/attemptId").asText()+":base");
        assertThat(trace.get("artifacts").size()).isEqualTo(4);
        mvc.perform(get("/api/artifacts/"+intermediate+"/provenance").header("Authorization",token("owner")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.artifact.fileName").value("model.json"))
                .andExpect(jsonPath("$.artifact.processorId").value("p")).andExpect(jsonPath("$.links.length()").value(2));
        for(var user:List.of("outsider","unprivileged"))
            mvc.perform(get("/api/model-training/runs/"+id+"/lineage").header("Authorization",token(user))).andExpect(status().isForbidden());
    }

    JsonNode completed(String id)throws Exception{
        long deadline=System.nanoTime()+12_000_000_000L;JsonNode value;
        do{value=detail(id);if(List.of("SUCCEEDED","FAILED").contains(value.at("/item/run/status").asText()))return value;Thread.sleep(30);}while(System.nanoTime()<deadline);
        throw new AssertionError("Training did not complete: "+value);
    }
    @Test void publishedPipelineConvertsInputsAndReusesArtifacts()throws Exception {
        Files.writeString(barrier.resolve("release"),"ready");
        var first=completed(start().at("/run/runId").asText());
        assertThat(first.at("/item/run/status").asText()).isEqualTo("SUCCEEDED");
        var pv=jdbc.queryForObject("SELECT pipeline_version_id FROM pipeline_version",String.class);
        var request="""
                {"workspaceId":"space","name":"Selected pipeline","pipelineVersionId":"%s","useGpu":false,"inputs":{
                "images":{"source":"dataset","datasetId":"d","versionId":"%s","kind":"images"},
                "labels":{"source":"labels","datasetId":"d","versionId":"%s","labelVersionId":"%s"}}}
                """.formatted(pv,version,version,label);
        mvc.perform(post("/api/model-training/runs").header("Authorization",token("owner")).contentType("application/json")
                .content(request.replace("\"images\":","\"unknown\":"))).andExpect(status().isBadRequest());
        for(int i=0;i<2;i++){
            var item=json.readTree(mvc.perform(post("/api/model-training/runs").header("Authorization",token("owner"))
                    .contentType("application/json").content(request)).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
            String id=item.at("/run/runId").asText();
            var result=completed(id);
            assertThat(result.at("/item/run/status").asText()).as(result.toString()).isEqualTo("SUCCEEDED");
            assertThat(result.at("/item/run/name").asText()).isEqualTo("Selected pipeline");
            assertThat(result.at("/inputs").size()).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM model_training_run_input i JOIN model_training_run r ON r.run_id=i.run_id "+
                    "JOIN pipeline_run_input p ON p.pipeline_run_id=r.pipeline_run_id AND p.pipeline_input_id=i.pipeline_input_id AND p.artifact_id=i.artifact_id "+
                    "JOIN pipeline_run pr ON pr.pipeline_run_id=p.pipeline_run_id WHERE r.run_id=? AND pr.pipeline_version_id=?",Integer.class,id,pv)).isEqualTo(2);
            var refs=training.inputs(id);
            if(i==1)for(var ref:refs)assertThat(request).contains(ref.artifactId());
            request="""
                    {"workspaceId":"space","name":"Selected pipeline","pipelineVersionId":"%s","inputs":{
                    "images":{"source":"artifact","artifactId":"%s"},"labels":{"source":"artifact","artifactId":"%s"}}}
                    """.formatted(pv,refs.get(0).artifactId(),refs.get(1).artifactId());
        }
        assertThat(training.models("space")).hasSize(3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pipeline_version",Integer.class)).isOne();
        mvc.perform(get("/api/model-training/artifacts?workspaceId=space").header("Authorization",token("owner")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].artifactId").exists());
        // 같은 공개 스테이지를 두 번 배치한 파이프라인에서 세 가지 원본을 함께 사용한다.
        var path="/api/pipelines/"+jdbc.queryForObject("SELECT pipeline_id FROM pipeline",String.class)+"/versions";
        var draft=json.readTree(mvc.perform(post(path).header("Authorization",token("owner")).contentType("application/json")
                .content("{\"baseVersionId\":\""+pv+"\"}")).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        var graph=(com.fasterxml.jackson.databind.node.ObjectNode)draft.get("definition");
        graph.withArray("inputs").addObject().put("key","validation").put("name","validation").set("position",graph.at("/inputs/0/position"));
        graph.withArray("stageNodes").addObject().put("key","other").put("label","Other").put("stageVersionId","sv").set("position",graph.at("/stageNodes/0/position"));
        graph.withArray("inputBindings").addObject().put("inputKey","validation").put("targetStageNodeKey","other").put("targetPort","images");
        graph.withArray("inputBindings").addObject().put("inputKey","labels").put("targetStageNodeKey","other").put("targetPort","labels");
        String next=draft.at("/version/pipelineVersionId").asText();
        mvc.perform(put(path+"/"+next+"/definition").header("Authorization",token("owner")).contentType("application/json")
                .content(graph.toString())).andExpect(status().isOk());
        mvc.perform(post(path+"/"+next+"/publish").header("Authorization",token("owner")).contentType("application/json")
                .content("{\"expectedRevision\":1}")).andExpect(status().isOk());
        String existing=json.readTree(request).at("/inputs/images/artifactId").asText();
        var mixed="""
                {"workspaceId":"space","name":"Mixed","pipelineVersionId":"%s","inputs":{
                "images":{"source":"dataset","datasetId":"d","versionId":"%s","kind":"images"},
                "labels":{"source":"labels","datasetId":"d","versionId":"%s","labelVersionId":"%s"},
                "validation":{"source":"artifact","artifactId":"%s"}}}
                """.formatted(next,version,version,label,existing);
        var accepted=json.readTree(mvc.perform(post("/api/model-training/runs").header("Authorization",token("owner"))
                .contentType("application/json").content(mixed)).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
        var result=completed(accepted.at("/run/runId").asText());
        assertThat(result.at("/item/run/status").asText()).as(result.toString()).isEqualTo("SUCCEEDED");
        assertThat(result.at("/inputs/2/artifactId").asText()).isEqualTo(existing);
        var trace=lineage(accepted.at("/run/runId").asText());
        assertThat(trace.get("stages").size()).isEqualTo(2);
        assertThat(trace.at("/stages/0/runId")).isNotEqualTo(trace.at("/stages/1/runId"));
        assertThat(trace.get("attempts").size()).isEqualTo(2);
        assertThat(trace.get("artifacts").size()).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stage_run WHERE pipeline_run_id=?",Integer.class,result.at("/item/run/pipelineRunId").asText())).isEqualTo(2);
    }
    @Test void repairsMissingTrainingCompletionWithoutRestartingPipeline() throws Exception {
        Files.writeString(barrier.resolve("release"),"ready");
        var id=start().at("/run/runId").asText();
        assertThat(completed(id).at("/item/run/status").asText()).isEqualTo("SUCCEEDED");
        var pipeline=training.run(id).pipelineRunId();
        jdbc.update("UPDATE model_training_run SET status='RUNNING',finished_at=NULL WHERE run_id=?",id);
        assertThat(trainingService.recoverPending()).isOne();
        assertThat(training.run(id).status()).isEqualTo("SUCCEEDED");
        assertThat(training.run(id).pipelineRunId()).isEqualTo(pipeline);
        assertThat(trainingService.recoverPending()).isZero();
    }

    @Test void preparesFilesOrCombinedDataset() {
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated("owner",null,List.of()));
        try {
            for(var kind:List.of("files","both")){
                var id=datasetArtifacts.create("space","d",version,kind);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM artifact_file WHERE artifact_id=?",Integer.class,id))
                        .isEqualTo(kind.equals("files")?1:3);
            }
        } finally { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
    }
    @Test void resumesPreparedImagesWithoutRecreatingThem()throws Exception {
        var now=OffsetDateTime.now();
        var current=instances.current();
        leases.insertInstance(new com.imageaiplatform.stage.domain.GpuLeaseRows.JavaInstance(
                "dead-preparer",current.hostId(),current.bootId(),current.pidNamespace(),2147483646L,
                now,now,now,"0","0"));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated("owner",null,List.of()));
        String images,labels;
        try {
            images=datasetArtifacts.create("space","d",version,"images");
            labels=labelArtifacts.create("space","d",version,label).artifactId();
        } finally { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
        training.insert(new Run("partial","space","Learning","d",version,label,labels,images,"sv",null,"PREPARING",
                "dead-preparer","new-claim",now.plusMinutes(5),null,null,null,now,now,"owner","owner",null,null,null));
        assertThat(training.setImage(Map.of("id","partial","artifact",images,"preparation","old-claim",
                "now",now,"actor","owner"))).isZero();
        long count=jdbc.queryForObject("SELECT COUNT(*) FROM artifact WHERE data_type='dataset'",Long.class);
        Files.writeString(barrier.resolve("release"),"ready");
        trainingService.recoverPending();
        var result=completed("partial");
        assertThat(result.at("/item/run/status").asText()).as(result.toString()).isEqualTo("SUCCEEDED");
        assertThat(training.run("partial").imageArtifactId()).isEqualTo(images);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM artifact WHERE data_type='dataset'",Long.class)).isEqualTo(count);
    }
    @Test void preparingHistoryKeepsResolvedImagesAndTimezone()throws Exception{
        var created=OffsetDateTime.parse("2026-12-17T10:15:30.123456+09:00");
        var deadline=created.plusMinutes(2);
        jdbc.update("""
            INSERT INTO artifact(artifact_id,workspace_id,data_type,status,protected_flag,created_at,updated_at,created_by,updated_by)
            VALUES('label-snapshot','space','labels','AVAILABLE',FALSE,?,?,'owner','owner'),
                  ('image-snapshot','space','images','AVAILABLE',FALSE,?,?,'owner','owner')
            """,created,created,created,created);
        var run=new Run("preparing","space","Learning","d",version,label,"label-snapshot","image-snapshot","sv",null,"PREPARING",
                instances.current().instanceId(),UUID.randomUUID().toString(),deadline,null,null,null,created,created,"owner","owner",null,null,null);
        training.insert(run);

        assertThat(training.run(run.runId())).isEqualTo(run);
        assertThat(training.item(run.runId()).run()).isEqualTo(run);
        var response=detail(run.runId()).at("/item/run");
        assertThat(response.get("status").asText()).isEqualTo("PREPARING");
        assertThat(response.get("labelArtifactId").asText()).isEqualTo("label-snapshot");
        for(var field:List.of("imageArtifactId","preparingInstanceId","preparationId","preparationDeadlineAt")) {
            assertThat(response.has(field)).isFalse();
        }
    }
    @Test void queuesRunsFreezesOverwrittenLabelsAndReusesPipelineVersion()throws Exception{
        mvc.perform(get("/api/model-training/stages?workspaceId=space").header("Authorization",token("owner"))).andExpect(status().isOk()).andExpect(jsonPath("$[0].stageVersionId").value("sv"));
        var first=start();String id=first.at("/run/runId").asText();long deadline=System.nanoTime()+5_000_000_000L;
        while(!Files.exists(barrier.resolve("started"))&&System.nanoTime()<deadline)Thread.sleep(20);
        assertThat(Files.exists(barrier.resolve("started"))).isTrue();assertThat(training.run(id).useGpu()).isNull();
        jdbc.update("UPDATE processor_version SET gpu_required=TRUE WHERE processor_version_id='pv'");
        var second=json.readTree(mvc.perform(post("/api/model-training/runs").header("Authorization",token("owner"))
                .contentType("application/json").content(body(label).replace("{","{\"useGpu\":false,")))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.run.useGpu").value(false)).andReturn().getResponse().getContentAsString());
        String secondId=second.at("/run/runId").asText();assertThat(second.at("/run/status").asText()).isEqualTo("QUEUED");
        mvc.perform(get("/api/model-training/runs?workspaceId=space").header("Authorization",token("owner"))).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(put("/api/datasets/d/versions/"+version+"/label-versions/"+label).header("Authorization",token("owner")).contentType("application/json").content("{\"labels\":[\"new\"],\"images\":"+imagesJson.replace("old,label","new")+"}")).andExpect(status().isOk());
        mvc.perform(delete("/api/datasets/d/versions/"+version+"/label-versions/"+label)
                .header("Authorization",token("owner"))).andExpect(status().isNoContent());
        mvc.perform(get("/api/datasets/d/versions/"+version+"/label-versions/"+label)
                .header("Authorization",token("owner"))).andExpect(status().isNotFound());
        Files.writeString(barrier.resolve("release"),"ready");var result=completed(id);assertThat(result.at("/item/run/status").asText()).as(result.toString()).isEqualTo("SUCCEEDED");assertThat(completed(secondId).at("/item/run/status").asText()).isEqualTo("SUCCEEDED");
        assertThat(training.run(id).imageArtifactId()).isNotNull();
        assertThat(training.run(id).pipelineRunId()).isNotNull().isNotEqualTo(training.run(secondId).pipelineRunId());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pipeline_version WHERE status='PUBLISHED'",Integer.class)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pipeline_run_input",Integer.class)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pipeline_run WHERE use_gpu=FALSE",Integer.class)).isOne();
        assertThat(training.models("space")).hasSize(2);
        assertThat(training.run(id)).extracting(Run::preparingInstanceId,Run::preparationId,Run::preparationDeadlineAt)
                .containsExactly(null,null,null);
        assertThat(result.at("/item/run/labelVersionId").asText()).isEqualTo(label);
        assertThat(result.at("/item/labelVersionNumber").asInt()).isEqualTo(1);
        var file=result.at("/files/0");var path="/api/model-training/runs/"+id+"/artifacts/"+file.get("artifactId").asText()+"/files/"+file.get("fileId").asText();
        var bytes=mvc.perform(get(path).header("Authorization",token("owner"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();assertThat(new String(bytes)).contains("old,label","verified","wafer");
        assertThat(result.at("/execution/attempts/0/stdoutText").asText()).contains("training stage executed");
        mvc.perform(get(path).header("Authorization",token("outsider"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/model-training/runs/"+id).header("Authorization",token("outsider"))).andExpect(status().isForbidden());
    }
    @Test void changedStageCreatesAnotherPublishedVersionAndKeepsFirstRun()throws Exception{
        Files.writeString(barrier.resolve("release"),"ready");
        var first=start().at("/run/runId").asText();
        assertThat(completed(first).at("/item/run/status").asText()).isEqualTo("SUCCEEDED");
        jdbc.update("INSERT INTO stage_version(stage_version_id,stage_id,version_no,status,revision,viewport_x,viewport_y,viewport_zoom) VALUES('sv2','s',2,'PUBLISHED',1,0,0,1)");
        jdbc.update("INSERT INTO stage_processor_node(processor_node_id,stage_version_id,client_key,processor_version_id,label,position_x,position_y,parameters_json) SELECT 'n2','sv2',client_key,processor_version_id,label,0,0,parameters_json FROM stage_processor_node WHERE processor_node_id='node'");
        jdbc.update("INSERT INTO stage_input(stage_input_id,stage_version_id,input_name,position_x,position_y) VALUES('i2','sv2','images',0,0),('l2','sv2','labels',0,150)");
        jdbc.update("INSERT INTO stage_input_binding(binding_id,stage_input_id,target_processor_node_id,target_processor_input_id) VALUES('bi2','i2','n2','images'),('bl2','l2','n2','labels')");
        jdbc.update("INSERT INTO stage_output(stage_output_id,stage_version_id,output_name,source_processor_node_id,source_processor_output_id,position_x,position_y) VALUES('so2','sv2','model','n2','model',400,0)");
        var second=json.readTree(mvc.perform(post("/api/model-training/runs").header("Authorization",token("owner"))
                .contentType("application/json").content(body(label).replace("sv","sv2")))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).at("/run/runId").asText();
        var result=completed(second);
        assertThat(result.at("/item/run/status").asText()).as(result.toString()).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pipeline",Integer.class)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT pipeline_version_id) FROM pipeline_run",Integer.class)).isEqualTo(2);
        var files=detail(first).get("files");
        assertThat(files.get(0).get("portName").asText()).isEqualTo("model");
        // 파이프라인 연결 전 학습 이력도 같은 파일과 모델을 조회할 수 있다.
        jdbc.update("UPDATE model_training_run SET pipeline_run_id=NULL WHERE run_id=?",first);
        assertThat(detail(first).get("files")).isEqualTo(files);
        assertThat(lineage(first).get("stages").size()).isOne();
        assertThat(training.models("space")).hasSize(2);
    }
    @Test void rejectsUnrelatedIncompleteAndUnpublishedInputsBeforeQueueing()throws Exception{
        mvc.perform(post("/api/model-training/runs").header("Authorization",token("owner")).contentType("application/json").content(body(otherLabel))).andExpect(status().isNotFound());
        var incomplete=createLabel(version,"[]");mvc.perform(post("/api/model-training/runs").header("Authorization",token("owner")).contentType("application/json").content(body(incomplete))).andExpect(status().isBadRequest());
        jdbc.update("UPDATE stage_version SET status='DRAFT' WHERE stage_version_id='sv'");mvc.perform(post("/api/model-training/runs").header("Authorization",token("owner")).contentType("application/json").content(body(label))).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM model_training_run",Integer.class)).isZero();assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM artifact",Integer.class)).isZero();
    }
    @Test void missingEntryPointFailsTrainingWithoutLeavingAStage()throws Exception {
        jdbc.update("UPDATE processor_version SET entry_point='missing.py' WHERE processor_version_id='pv'");
        var result=completed(start().at("/run/runId").asText());
        assertThat(result.at("/item/run/status").asText()).isEqualTo("FAILED");
        assertThat(result.at("/item/run/error").asText()).contains("진입점");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stage_run",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT error FROM pipeline_run WHERE status='FAILED' AND finished_at IS NOT NULL",String.class))
                .isEqualTo(result.at("/item/run/error").asText());
    }

    @Test void recordsFailedStageAndPublishesNoModel()throws Exception{
        jdbc.update("UPDATE processor_version SET entry_point='fail.py' WHERE processor_version_id='pv'");var submitted=start();var result=completed(submitted.at("/run/runId").asText());
        assertThat(lineage(submitted.at("/run/runId").asText()).at("/attempts/0/status").asText()).isEqualTo("FAILED");
        assertThat(result.at("/item/run/status").asText()).isEqualTo("FAILED");assertThat(result.at("/item/run/error").asText()).contains("training fixture failed");assertThat(result.get("files")).isEmpty();assertThat(result.at("/execution/attempts/0/status").asText()).isEqualTo("FAILED");
    }
    @Test void enforcesPermissionsAndSpaceBeforeCreatingInputArtifacts()throws Exception{
        mvc.perform(post("/api/model-training/runs").contentType("application/json").content(body(label))).andExpect(status().isUnauthorized());
        for(var user:List.of("outsider","unprivileged"))mvc.perform(post("/api/model-training/runs").header("Authorization",token(user)).contentType("application/json").content(body(label))).andExpect(status().isForbidden());
        mvc.perform(get("/api/model-training/runs?workspaceId=space").header("Authorization",token("outsider"))).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM model_training_run",Integer.class)).isZero();assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM artifact",Integer.class)).isZero();
    }
}
