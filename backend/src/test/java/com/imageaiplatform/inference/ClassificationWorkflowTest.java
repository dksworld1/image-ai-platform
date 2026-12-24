package com.imageaiplatform.inference;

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
        int index=0;for(var action:List.of("train","infer","evaluate")) {
            final String value=action;int n=index++;
            r.add("app.stage-execution.deployments["+n+"].code-ref",()->"local-image-classification-"+value+"-v1");r.add("app.stage-execution.deployments["+n+"].directory",()->Path.of("plugins/local/image-classification-"+value+"-v1").toAbsolutePath().toString());
        }
        r.add("app.stage-execution.runtimes[0].runtime-ref",()->"local-python");r.add("app.stage-execution.runtimes[0].executable",()->"python3");r.add("app.stage-execution.work-directory",()->ROOT.resolve("runs").toString());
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
    @Test void actualDigitsTrainingModelCatalogInferenceModalImageAndIndependentEvaluation()throws Exception {
        Assumptions.assumeTrue(Files.exists(DATA.resolve("collection.json")),"실제 데이터 검증 전 python3 src/test/python/collect_digits.py target/ml-digits 실행");
        mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();var jdbc=new JdbcTemplate(source);authorization="Bearer "+tokens.issue(jdbc.queryForObject("SELECT user_key FROM auth_user WHERE user_id='admin'",String.class)).value();
        var collection=json.readTree(DATA.resolve("collection.json").toFile());var train=upload("train",collection);var test=upload("test",collection);
        var choices=getJson("/api/model-inference/stages?workspaceId="+SPACE);var stageIds=new HashMap<String,String>();choices.forEach(s->stageIds.put(s.get("name").asText(),s.get("stageVersionId").asText()));
        var queued=postJson("/api/model-training/runs",Map.of("workspaceId",SPACE,"name","Real digits model","datasetId",train.datasetId(),"datasetVersionId",train.versionId(),"labelVersionId",train.labelId(),"stageVersionId",stageIds.get("이미지 분류 학습")),202);
        var trained=complete("/api/model-training",queued.at("/run/runId").asText());assertThat(trained.at("/item/run/status").asText()).isEqualTo("SUCCEEDED");
        String model=null;for(var file:trained.get("files"))if(file.get("portName").asText().equals("model"))model=file.get("artifactId").asText();assertThat(model).isNotNull();
        var catalog=getJson("/api/models?workspaceId="+SPACE);assertThat(catalog.size()).isEqualTo(1);assertThat(catalog.at("/0/name").asText()).isEqualTo("Real digits model");
        var metadata=getJson("/api/models/"+model);assertThat(metadata.at("/metadata/classes").size()).isEqualTo(10);assertThat(metadata.at("/metadata/metrics/sampleCount").asInt()).isEqualTo(60);assertThat(metadata.at("/metadata/coefficients").isMissingNode()).isTrue();
        var inferred=postJson("/api/model-inference/runs",Map.of("workspaceId",SPACE,"name","Real digits inference","stageVersionId",stageIds.get("이미지 분류 추론"),"inputs",Map.of("images",Map.of("datasetId",test.datasetId(),"versionId",test.versionId(),"kind","images"),"model",Map.of("artifactId",model))),202);
        String inferenceId=inferred.at("/run/runId").asText();var prediction=complete("/api/model-inference",inferenceId);assertThat(prediction.at("/item/run/status").asText()).isEqualTo("SUCCEEDED");
        var results=getJson("/api/model-inference/runs/"+inferenceId+"/results");assertThat(results.get("images").size()).isEqualTo(100);var image=results.at("/images/0");assertThat(image.get("imageId").isNull()).isFalse();
        var imagePath="/api/model-inference/runs/"+inferenceId+"/images/images/"+image.get("imageId").asText();mvc.perform(get(imagePath).header("Authorization",authorization)).andExpect(status().isOk()).andExpect(content().contentType("image/png"));
        mvc.perform(get("/api/model-inference/runs/"+inferenceId+"/images/images/unrelated").header("Authorization",authorization)).andExpect(status().isNotFound());
        String predictions=prediction.at("/files/0/artifactId").asText();
        var evaluation=postJson("/api/model-inference/runs",Map.of("workspaceId",SPACE,"name","Independent digits evaluation","stageVersionId",stageIds.get("이미지 분류 평가"),"inputs",Map.of("predictions",Map.of("artifactId",predictions),"model",Map.of("artifactId",model),"labels",Map.of("datasetId",test.datasetId(),"versionId",test.versionId(),"kind","labels","labelVersionId",test.labelId()))),202);
        String evaluationId=evaluation.at("/run/runId").asText();assertThat(complete("/api/model-inference",evaluationId).at("/item/run/status").asText()).isEqualTo("SUCCEEDED");
        var metrics=getJson("/api/model-inference/runs/"+evaluationId+"/results").get("metrics");assertThat(metrics.get("sampleCount").asInt()).isEqualTo(100);assertThat(metrics.get("accuracy").asDouble()).isGreaterThan(.7);assertThat(metrics.get("confusionMatrix").size()).isEqualTo(10);
        var input=getJson("/api/model-inference/runs/"+evaluationId).get("inputs");boolean snapshot=false;for(var row:input)if(row.get("portName").asText().equals("labels"))snapshot=row.get("artifactId").isTextual()&&row.get("datasetId").isNull();assertThat(snapshot).isTrue();
        jdbc.update("INSERT INTO auth_user(user_key,user_id,username,password_hash) VALUES('outside','outside','Outside','unused')");jdbc.update("INSERT INTO auth_user_role(user_key,role_code) VALUES('outside','admin')");String outside="Bearer "+tokens.issue("outside").value();
        for(var path:List.of("/api/models?workspaceId="+SPACE,"/api/models/"+model,"/api/model-inference/runs/"+inferenceId+"/results",imagePath))mvc.perform(get(path).header("Authorization",outside)).andExpect(status().isForbidden());
    }
}
