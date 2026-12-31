package com.imageaiplatform.stage;

import com.imageaiplatform.TestPython;
import com.imageaiplatform.auth.service.JwtTokenService;
import com.imageaiplatform.artifact.service.ArtifactService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.Filter;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"datasource.app.url=jdbc:h2:mem:processor-manifest;DB_CLOSE_DELAY=-1","datasource.audit.url=jdbc:h2:mem:manifest-audit;DB_CLOSE_DELAY=-1","datasource.catalog.url=jdbc:h2:mem:manifest-catalog;DB_CLOSE_DELAY=-1","datasource.archive.url=jdbc:h2:mem:manifest-archive;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
class ProcessorManifestTest {
    @Autowired com.imageaiplatform.stage.dao.StageExecutionDao execution;
    static final Path ROOT=Path.of("target","manifest-"+UUID.randomUUID()).toAbsolutePath().resolve("manifest-test");
    @DynamicPropertySource static void settings(DynamicPropertyRegistry r)throws Exception{
        Files.createDirectories(ROOT);
        Files.copy(Path.of("plugins/local/image-rotate-v1/processor.py"),ROOT.resolve("processor.py"));
        r.add("app.stage-execution.plugin-root",()->ROOT.getParent().toString());
        r.add("app.stage-execution.runtimes[0].runtime-ref",()->"db-python");
        r.add("app.stage-execution.runtimes[0].executable", TestPython::executable);
        r.add("app.stage-execution.runtimes[1].runtime-ref",()->"manifest-python");r.add("app.stage-execution.runtimes[1].executable",()->ROOT.resolve("must-not-run-python").toString());
        r.add("app.storage.artifacts.roots[local]",()->ROOT.resolve("artifacts").toString());r.add("app.stage-execution.work-directory",()->ROOT.resolve("runs").toString());
        r.add("app.storage.artifacts.roots[work]",()->ROOT.resolve("runs").toString());
    }
    @Autowired WebApplicationContext context;@Autowired @Qualifier("springSecurityFilterChain") Filter security;
    @Autowired @Qualifier("appDataSource") DataSource source;@Autowired JwtTokenService tokens;@Autowired ArtifactService artifacts;
    JdbcTemplate jdbc;MockMvc mvc;final ObjectMapper json=new ObjectMapper();
    String token(String user){return "Bearer "+tokens.issue(user).value();}
    @BeforeEach void setup()throws Exception{
        jdbc=new JdbcTemplate(source);mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
        for(var table:new String[]{"stage_run_output","artifact_provenance","processor_attempt_output","processor_attempt_input","processor_attempt","processor_run","stage_run_input","stage_run","stage_input_binding","stage_processor_edge","stage_output","stage_processor_node","stage_input","stage_version","stage","processor_input","processor_output","processor_version","processor","artifact_file","artifact","workspace_member","workspace","auth_user_role","auth_role_permission","auth_role","auth_user"})jdbc.update("DELETE FROM "+table);
        jdbc.update("INSERT INTO auth_role(role_code,display_name) VALUES('all','All')");jdbc.update("INSERT INTO auth_role_permission(role_code,permission_code) SELECT 'all',permission_code FROM auth_permission");
        for(var u:new String[]{"owner","member","outsider","unprivileged"}){
            jdbc.update("INSERT INTO auth_user(user_key,user_id,username,password_hash) VALUES(?,?,?,'unused')",u,u,u);
            if(!u.equals("unprivileged"))jdbc.update("INSERT INTO auth_user_role(user_key,role_code) VALUES(?,'all')",u);
        }
        jdbc.update("INSERT INTO workspace(workspace_id,name,owner_user_key) VALUES('space','Space','owner')");
        for(var u:new String[]{"owner","member","unprivileged"})jdbc.update("INSERT INTO workspace_member(workspace_id,user_key,role_code,status,joined_at) VALUES('space',?,'MEMBER','ACTIVE',CURRENT_TIMESTAMP)",u);
        manifest("image.rotate.v1","1.0.0");
    }
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    void manifest(String id,String version)throws Exception{
        var text=Files.readString(Path.of("plugins/local/image-rotate-v1/manifest.yaml"))
                .replace("image.rotate.v1",id).replace("1.0.0",version);
        Files.writeString(ROOT.resolve("manifest.yaml"),text+"runtimeRef: manifest-python\n");
    }
    JsonNode register()throws Exception{return json.readTree(mvc.perform(post("/api/processors/register").header("Authorization",token("owner")).contentType("application/json").content("{\"workspaceId\":\"space\",\"codeRef\":\"manifest-test\",\"runtimeRef\":\"db-python\"}")).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());}
    @Test void rejectsNonRelativePluginReferences() throws Exception {
        for (String ref : List.of("/manifest-test", "C:/manifest-test", "manifest-test/../manifest-test", "./manifest-test")) {
            mvc.perform(post("/api/processors/register").header("Authorization",token("owner"))
                    .contentType("application/json").content(json.writeValueAsString(java.util.Map.of(
                            "workspaceId","space","codeRef",ref,"runtimeRef","db-python"))))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test void registersManifestAndExecutesUsingDatabaseRuntimeInsteadOfManifestHint()throws Exception{
        var registered=register();String processor=registered.get("processorVersionId").asText();
        assertThat(registered.get("moduleId").asText()).isEqualTo("image.rotate.v1");assertThat(registered.get("runtimeRef").asText()).isEqualTo("db-python");
        assertThat(jdbc.queryForObject("SELECT module_version FROM processor_version",String.class)).isEqualTo("1.0.0");
        assertThat(jdbc.queryForObject("SELECT runtime_ref FROM processor_version",String.class)).isEqualTo("db-python");
        assertThat(jdbc.queryForObject("SELECT parameter_defaults_json FROM processor_version",String.class)).contains("angle");
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated("owner",null,List.of()));
        var image=new java.awt.image.BufferedImage(3,2,java.awt.image.BufferedImage.TYPE_INT_RGB);
        image.setRGB(0,0,0xff0000);var bytes=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(image,"png",bytes);
        var input=artifacts.createArtifact("space","images",null,null,null,null,false);
        artifacts.addFile(input.artifactId(),"a.png","image/png",new ByteArrayInputStream(bytes.toByteArray()),bytes.size());artifacts.completeArtifact(input.artifactId());SecurityContextHolder.clearContext();
        var stage=json.readTree(mvc.perform(post("/api/stages").header("Authorization",token("owner")).contentType("application/json").content("{\"workspaceId\":\"space\",\"name\":\"Manifest stage\"}")).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String path="/api/stages/"+stage.at("/stage/stageId").asText()+"/versions/"+stage.at("/version/stageVersionId").asText();
        var definition="""
            {"schemaVersion":1,"expectedRevision":0,"viewport":{"x":0,"y":0,"zoom":1},"inputs":[{"key":"source","name":"source","position":{"x":0,"y":0}}],"processorNodes":[{"key":"copy","processorVersionId":"%s","label":"Copy","position":{"x":200,"y":0},"parameters":{}}],"processorEdges":[],"inputBindings":[{"inputKey":"source","targetProcessorNodeKey":"copy","targetPort":"images"}],"outputs":[{"name":"result","sourceProcessorNodeKey":"copy","sourcePort":"rotated","position":{"x":400,"y":0}}]}
            """.formatted(processor);
        mvc.perform(put(path+"/definition").header("Authorization",token("owner")).contentType("application/json").content(definition)).andExpect(status().isOk());
        mvc.perform(post(path+"/publish").header("Authorization",token("owner")).contentType("application/json").content("{\"expectedRevision\":1}")).andExpect(status().isOk());
        // Registered DB values are used even if the deployed manifest changes afterwards.
        Files.writeString(ROOT.resolve("manifest.yaml"),"runtimeRef: nonexistent\n");
        var accepted=json.readTree(mvc.perform(post(path+"/runs").header("Authorization",token("owner")).contentType("application/json").content("{\"inputs\":{\"source\":{\"artifactId\":\""+input.artifactId()+"\"}}}"))
            .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
        String runId=accepted.at("/run/runId").asText();
        com.fasterxml.jackson.databind.JsonNode result=accepted;
        for(int i=0;i<200 && "RUNNING".equals(result.at("/run/status").asText());i++) {
            Thread.sleep(50);
            result=json.readTree(mvc.perform(get("/api/stages/runs/"+runId).header("Authorization",token("owner")))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        }
        assertThat(result.at("/run/status").asText()).as(result.toString()).isEqualTo("SUCCEEDED");
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated("owner",null,List.of()));
        var output=result.at("/outputs/0/artifactId").asText();var file=artifacts.files(output).getFirst();
        try(var stream=artifacts.content(output,file.fileId()).contents()){
            var rotated=javax.imageio.ImageIO.read(stream);assertThat(rotated.getWidth()).isEqualTo(2);assertThat(rotated.getHeight()).isEqualTo(3);
            assertThat(rotated.getRGB(0,2)&0xffffff).isEqualTo(0xff0000);
        }
        SecurityContextHolder.clearContext();
    }
    @Test void pinsGpuRequirementPerVersion()throws Exception{
        var cpu=register().get("processorVersionId").asText();
        manifest("image.rotate.v2","2.0.0");
        Files.writeString(ROOT.resolve("manifest.yaml"),"gpuRequired: true\n",java.nio.file.StandardOpenOption.APPEND);
        var gpu=register().get("processorVersionId").asText();
        assertThat(execution.plugin(cpu).gpuRequired()).isFalse();
        assertThat(execution.plugin(gpu).gpuRequired()).isTrue();
    }
    @Test void createsDistinctVersionIdsAndRejectsDuplicateModuleOrVersion()throws Exception{
        var first=register();String body="{\"workspaceId\":\"space\",\"codeRef\":\"manifest-test\",\"runtimeRef\":\"db-python\"}";
        manifest("image.rotate.v1","2.0.0");mvc.perform(post("/api/processors/register").header("Authorization",token("owner")).contentType("application/json").content(body)).andExpect(status().isConflict());
        manifest("image.rotate.v2","1.0.0");mvc.perform(post("/api/processors/register").header("Authorization",token("owner")).contentType("application/json").content(body)).andExpect(status().isConflict());
        manifest("image.rotate.v2","2.0.0");var second=register();assertThat(second.get("processorId")).isEqualTo(first.get("processorId"));assertThat(second.get("processorVersionId")).isNotEqualTo(first.get("processorVersionId"));assertThat(second.get("versionNo").asInt()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processor",Integer.class)).isEqualTo(1);assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processor_version",Integer.class)).isEqualTo(2);
    }
    @Test void rejectsMissingRuntimeMalformedYamlAndEscapingEntryWithoutPartialRegistration()throws Exception{
        for(var runtime:List.of("","unknown"))mvc.perform(post("/api/processors/register").header("Authorization",token("owner")).contentType("application/json").content("{\"workspaceId\":\"space\",\"codeRef\":\"manifest-test\",\"runtimeRef\":\""+runtime+"\"}")).andExpect(status().isBadRequest());
        var body="{\"workspaceId\":\"space\",\"codeRef\":\"manifest-test\",\"runtimeRef\":\"db-python\"}";
        var text=Files.readString(ROOT.resolve("manifest.yaml"));
        for(var invalid:List.of(text.replace("familyId: image.rotate",""),text.replace("entryPoint: processor.py","entryPoint: ../outside.py"),text+"id: duplicate.id\n",text.replace("required: true","required: maybe"),text+"gpuRequired: 'true'\n",text+"gpuRequired: null\n")){
            Files.writeString(ROOT.resolve("manifest.yaml"),invalid);mvc.perform(post("/api/processors/register").header("Authorization",token("owner")).contentType("application/json").content(body)).andExpect(status().isBadRequest());
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processor",Integer.class)).isZero();assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processor_version",Integer.class)).isZero();
    }
    @Test void requiresRegistrationPermissionAndActiveWorkspaceManagement()throws Exception{
        String body="{\"workspaceId\":\"space\",\"codeRef\":\"manifest-test\",\"runtimeRef\":\"db-python\"}";
        mvc.perform(post("/api/processors/register").contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        for(var user:List.of("member","outsider","unprivileged"))mvc.perform(post("/api/processors/register").header("Authorization",token(user)).contentType("application/json").content(body)).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processor",Integer.class)).isZero();
    }
}
