package com.imageaiplatform.inference;

import com.imageaiplatform.TestPython;
import com.imageaiplatform.auth.service.JwtTokenService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.Filter;
import java.nio.file.*;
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

@SpringBootTest(properties={"datasource.app.url=jdbc:h2:mem:classification;DB_CLOSE_DELAY=-1","datasource.audit.url=jdbc:h2:mem:classification-audit;DB_CLOSE_DELAY=-1","datasource.catalog.url=jdbc:h2:mem:classification-catalog;DB_CLOSE_DELAY=-1","datasource.archive.url=jdbc:h2:mem:classification-archive;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
class ClassificationWorkflowTest {
    static final Path ROOT=Path.of("target","classification-"+UUID.randomUUID()).toAbsolutePath();
    static final Path DATA=Path.of("target","ml-digits").toAbsolutePath();
    static final String SPACE="00000000-0000-4000-8000-000000000001";
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("app.migration.app-locations[0]",()->"classpath:db/migration/app");r.add("app.migration.app-locations[1]",()->"classpath:db/seed/app/common");r.add("app.migration.app-locations[2]",()->"classpath:db/seed/app/local");
        r.add("app.stage-execution.runtimes[0].runtime-ref",()->"local-python");
        r.add("app.stage-execution.runtimes[0].executable", TestPython::executable);
        // 실제 숫자 데이터 회귀 검증은 Docker 없이 테스트용 Python으로 실행한다.
        r.add("app.stage-execution.runtimes[1].runtime-ref",()->"pytorch:torch251-cu124-v1");
        r.add("app.stage-execution.runtimes[1].executable", TestPython::executable);
        r.add("app.stage-execution.runtimes[2].runtime-ref",()->"pytorch-sklearn:torch251-cu124-v1");
        r.add("app.stage-execution.runtimes[2].executable", TestPython::executable);
        r.add("app.stage-execution.work-directory",()->ROOT.resolve("runs").toString());
        r.add("app.storage.artifacts.roots[work]",()->ROOT.resolve("runs").toString());
        r.add("app.storage.images.directory",()->ROOT.resolve("dataset").toString());r.add("app.storage.files.directory",()->ROOT.resolve("dataset").toString());r.add("app.storage.artifacts.roots[local]",()->ROOT.resolve("artifacts").toString());
    }
    @Autowired WebApplicationContext context;@Autowired @Qualifier("springSecurityFilterChain") Filter security;
    @Autowired @Qualifier("appDataSource") DataSource source;@Autowired JwtTokenService tokens;
    final ObjectMapper json=new ObjectMapper();MockMvc mvc;String authorization;
    record Data(String datasetId,String versionId,String labelId) {}
    JsonNode getJson(String path)throws Exception { return json.readTree(mvc.perform(get(path).header("Authorization",authorization)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()); }
    JsonNode postJson(String path,Object value,int status)throws Exception { return json.readTree(mvc.perform(post(path).header("Authorization",authorization).contentType("application/json").content(json.writeValueAsString(value))).andExpect(status().is(status)).andReturn().getResponse().getContentAsString()); }
    Data upload(String split,JsonNode collection)throws Exception {
        String dataset=postJson("/api/datasets",Map.of("name","Digits "+split,"workspaceIds",List.of(SPACE)),201).get(0).get("datasetId").asText();var names=new HashMap<String,String>();
        for(var row:collection.get(split)) {
            var filename=row.get("imagePath").asText();names.put(filename,row.get("label").asText());
            mvc.perform(multipart("/api/datasets/"+dataset+"/images").file(new MockMultipartFile("file",filename,"image/png",Files.readAllBytes(DATA.resolve(row.get("path").asText())))).header("Authorization",authorization)).andExpect(status().isCreated());
        }
        var version=postJson("/api/datasets/"+dataset+"/versions",Map.of(),201).get("versionId").asText();var images=new ArrayList<Map<String,Object>>();
        for(var row:getJson("/api/datasets/"+dataset+"/versions/"+version+"/entries")) images.add(Map.of("imageId",row.get("entryId").asText(),"labels",List.of(Map.of("name",names.get(row.get("originalFilename").asText())))));
        var label=postJson("/api/datasets/"+dataset+"/versions/"+version+"/label-versions",Map.of("name","Digits truth","labels",List.of("0","1","2","3","4","5","6","7","8","9"),"images",images),201).get("labelVersionId").asText();return new Data(dataset,version,label);
    }
    JsonNode complete(String base,String id)throws Exception {
        long end=System.nanoTime()+30_000_000_000L;JsonNode result;
        do { result=getJson(base+"/runs/"+id);if(List.of("SUCCEEDED","FAILED").contains(result.at("/item/run/status").asText()))return result;Thread.sleep(30); } while(System.nanoTime()<end);
        throw new AssertionError("Execution did not finish: "+result);
    }
    @Test
    @org.springframework.transaction.annotation.Transactional("appTransactionManager")
    void migratesOnlyLocalClassificationDefaults() {
        var jdbc=new JdbcTemplate(source);
        var sql="SELECT runtime_ref FROM processor_version WHERE module_id=? ORDER BY processor_version_id";
        String infer="image.classification.infer.v1", evaluate="image.classification.evaluate.v1";
        assertThat(jdbc.queryForList(sql,String.class,infer)).containsExactly("pytorch:torch251-cu124-v1","pytorch:torch251-cu124-v1");
        assertThat(jdbc.queryForList(sql,String.class,evaluate)).containsExactly("pytorch-sklearn:torch251-cu124-v1","pytorch-sklearn:torch251-cu124-v1");
        jdbc.update("UPDATE processor_version SET runtime_ref='local-python' WHERE module_id IN (?,?)",infer,evaluate);
        jdbc.update("UPDATE processor_version SET runtime_ref='custom:v2' WHERE processor_version_id='c3988920-6c87-5447-823c-664d6bfa1448'");
        var migration=new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                new org.springframework.core.io.ClassPathResource("db/seed/app/local/V67__classification_docker_runtimes.sql"));
        migration.execute(source);
        migration.execute(source);
        assertThat(jdbc.queryForList(sql,String.class,infer)).containsExactly("custom:v2","pytorch:torch251-cu124-v1");
        assertThat(jdbc.queryForList(sql,String.class,evaluate)).containsExactly("pytorch-sklearn:torch251-cu124-v1","pytorch-sklearn:torch251-cu124-v1");
    }

    @Test void actualDigitsTrainingModelCatalogInferenceModalImageAndIndependentEvaluation()throws Exception {
        Assumptions.assumeTrue(Files.exists(DATA.resolve("collection.json")),"실제 데이터 검증 전 "+TestPython.executable()+" src/test/python/collect_digits.py target/ml-digits 실행");
        mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();var jdbc=new JdbcTemplate(source);authorization="Bearer "+tokens.issue(jdbc.queryForObject("SELECT user_key FROM auth_user WHERE user_id='admin'",String.class)).value();
        var collection=json.readTree(DATA.resolve("collection.json").toFile());var train=upload("train",collection);var test=upload("test",collection);
        var choices=getJson("/api/model-inference/stages?workspaceId="+SPACE);var stageIds=new HashMap<String,String>();choices.forEach(s->stageIds.put(s.get("name").asText(),s.get("stageVersionId").asText()));
        var queued=postJson("/api/model-training/runs",Map.of("workspaceId",SPACE,"name","Real digits model","datasetId",train.datasetId(),"datasetVersionId",train.versionId(),"labelVersionId",train.labelId(),"stageVersionId",stageIds.get("이미지 분류 학습")),202);
        var trained=complete("/api/model-training",queued.at("/run/runId").asText());assertThat(trained.at("/item/run/status").asText()).isEqualTo("SUCCEEDED");
        String model=null;for(var file:trained.get("files"))if(file.get("portName").asText().equals("model"))model=file.get("artifactId").asText();assertThat(model).isNotNull();
        assertThat(trained.path("inputArtifacts").size()).isEqualTo(2);
        var modelOrigin=getJson("/api/artifacts/"+model+"/provenance");
        assertThat(modelOrigin.at("/artifact/trainingName").asText()).isEqualTo("Real digits model");
        assertThat(modelOrigin.at("/links").size()).isEqualTo(2);
        var origins=new HashSet<String>();
        for(var link:modelOrigin.get("links")) {
            var input=getJson("/api/artifacts/"+link.get("artifactId").asText()+"/provenance").get("artifact");
            origins.add(input.path("originType").asText());
            assertThat(input.path("datasetVersionId").asText()).isEqualTo(train.versionId());
        }
        assertThat(origins).contains("DATASET_VERSION","LABEL_VERSION");
        var catalog=getJson("/api/models?workspaceId="+SPACE);assertThat(catalog.size()).isEqualTo(1);assertThat(catalog.at("/0/name").asText()).isEqualTo("Real digits model");
        var metadata=getJson("/api/models/"+model);assertThat(metadata.at("/metadata/classes").size()).isEqualTo(10);assertThat(metadata.at("/metadata/metrics/sampleCount").asInt()).isEqualTo(60);assertThat(metadata.at("/metadata/coefficients").isMissingNode()).isTrue();
        var draft=postJson("/api/pipelines",Map.of("workspaceId",SPACE,"name","Digits inference"),201);
        var pv=draft.at("/version/pipelineVersionId").asText();
        var pipelinePath="/api/pipelines/"+draft.at("/pipeline/pipelineId").asText()+"/versions/"+pv;
        var graph=(com.fasterxml.jackson.databind.node.ObjectNode)draft.get("definition");
        var pos=json.createObjectNode().put("x",0).put("y",0);
        for(var port:List.of("images","model","labels")){
            graph.withArray("inputs").addObject().put("key",port).put("name",port).set("position",pos);
            for(var node:List.of("infer","evaluate")){
                if(port.equals("model") || port.equals(node.equals("infer")?"images":"labels"))
                    graph.withArray("inputBindings").addObject().put("inputKey",port).put("targetStageNodeKey",node).put("targetPort",port);
            }
        }
        for(var node:List.of("infer","evaluate")){
            String stage=node.equals("infer")?"이미지 분류 추론":"이미지 분류 평가";
            String port=node.equals("infer")?"predictions":"metrics";
            graph.withArray("stageNodes").addObject().put("key",node).put("label",node).put("stageVersionId",stageIds.get(stage)).set("position",pos);
            graph.withArray("outputs").addObject().put("name",port).put("sourceStageNodeKey",node).put("sourcePort",port).set("position",pos);
        }
        graph.withArray("stageEdges").addObject().put("sourceStageNodeKey","infer").put("sourcePort","predictions")
                .put("targetStageNodeKey","evaluate").put("targetPort","predictions");
        mvc.perform(put(pipelinePath+"/definition").header("Authorization",authorization).contentType("application/json").content(graph.toString())).andExpect(status().isOk());
        postJson(pipelinePath+"/publish",Map.of("expectedRevision",1),200);
        var inferred=postJson("/api/model-inference/runs",Map.of("workspaceId",SPACE,"name","Real digits inference","pipelineVersionId",pv,"useGpu",false,
                "inputs",Map.of("images",Map.of("datasetId",test.datasetId(),"versionId",test.versionId(),"kind","images"),
                        "labels",Map.of("datasetId",test.datasetId(),"versionId",test.versionId(),"kind","labels","labelVersionId",test.labelId()),
                        "model",Map.of("artifactId",model))),202);
        String inferenceId=inferred.at("/run/runId").asText();var prediction=complete("/api/model-inference",inferenceId);assertThat(prediction.at("/item/run/status").asText()).isEqualTo("SUCCEEDED");
        assertThat(prediction.at("/inputArtifacts/model").asText()).isEqualTo(model);
        var results=getJson("/api/model-inference/runs/"+inferenceId+"/results");assertThat(results.get("images").size()).isEqualTo(100);var image=results.at("/images/0");assertThat(image.get("imageId").isNull()).isFalse();
        var imagePath="/api/model-inference/runs/"+inferenceId+"/images/images/"+image.get("imageId").asText();mvc.perform(get(imagePath).header("Authorization",authorization)).andExpect(status().isOk()).andExpect(content().contentType("image/png"));
        mvc.perform(get("/api/model-inference/runs/"+inferenceId+"/images/images/unrelated").header("Authorization",authorization)).andExpect(status().isNotFound());
        assertThat(results.at("/metrics/sampleCount").asInt()).isEqualTo(100);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stage_run WHERE pipeline_run_id=?",Integer.class,prediction.at("/item/run/pipelineRunId").asText())).isEqualTo(2);
        String predictions=null;
        for(var file:prediction.get("files"))if("predictions".equals(file.path("portName").asText()))predictions=file.path("artifactId").asText();
        assertThat(predictions).isNotNull();
        var evaluation=postJson("/api/model-inference/runs",Map.of("workspaceId",SPACE,"name","Independent digits evaluation","stageVersionId",stageIds.get("이미지 분류 평가"),"inputs",Map.of("predictions",Map.of("artifactId",predictions),"model",Map.of("artifactId",model),"labels",Map.of("datasetId",test.datasetId(),"versionId",test.versionId(),"kind","labels","labelVersionId",test.labelId()))),202);
        String evaluationId=evaluation.at("/run/runId").asText();assertThat(complete("/api/model-inference",evaluationId).at("/item/run/status").asText()).isEqualTo("SUCCEEDED");
        var uses=getJson("/api/artifacts/"+model+"/provenance?direction=downstream");
        assertThat(uses.at("/links").size()).isEqualTo(3);
        assertThat(uses.at("/artifact/trainingName").asText()).isEqualTo("Real digits model");
        var metrics=getJson("/api/model-inference/runs/"+evaluationId+"/results").get("metrics");assertThat(metrics.get("sampleCount").asInt()).isEqualTo(100);assertThat(metrics.get("accuracy").asDouble()).isGreaterThan(.7);assertThat(metrics.get("confusionMatrix").size()).isEqualTo(10);
        var input=getJson("/api/model-inference/runs/"+evaluationId).get("inputs");boolean snapshot=false;for(var row:input)if(row.get("portName").asText().equals("labels"))snapshot=row.get("artifactId").isTextual()&&row.get("datasetId").isNull();assertThat(snapshot).isTrue();
        jdbc.update("DELETE FROM artifact_provenance");
        new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                new org.springframework.core.io.ClassPathResource("db/seed/app/common/V66__backfill_artifact_provenance.sql")).execute(source);
        var restored=getJson("/api/artifacts/"+model+"/provenance");
        assertThat(restored.at("/artifact/trainingName").asText()).isEqualTo("Real digits model");
        assertThat(restored.at("/artifact/recordedVia").asText()).isEqualTo("BACKFILL");
        var restoredLabel=getJson("/api/artifacts/"+trained.at("/inputArtifacts/labels").asText()+"/provenance");
        assertThat(restoredLabel.at("/artifact/labelVersionId").asText()).isEqualTo(train.labelId());
        assertThat(restoredLabel.at("/artifact/labelName").asText()).isEqualTo("Digits truth");
        assertThat(restoredLabel.at("/artifact/datasetName").asText()).isEqualTo("Digits train");
        jdbc.update("INSERT INTO auth_user(user_key,user_id,username,password_hash) VALUES('outside','outside','Outside','unused')");jdbc.update("INSERT INTO auth_user_role(user_key,role_code) VALUES('outside','admin')");String outside="Bearer "+tokens.issue("outside").value();
        for(var path:List.of("/api/models?workspaceId="+SPACE,"/api/models/"+model,"/api/model-inference/runs/"+inferenceId+"/results",imagePath))mvc.perform(get(path).header("Authorization",outside)).andExpect(status().isForbidden());
    }
}
