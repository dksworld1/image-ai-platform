package com.imageaiplatform.stage;

import com.imageaiplatform.auth.service.JwtTokenService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.Filter;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"datasource.app.url=jdbc:h2:mem:stage-test;DB_CLOSE_DELAY=-1","datasource.audit.url=jdbc:h2:mem:stage-audit;DB_CLOSE_DELAY=-1","datasource.catalog.url=jdbc:h2:mem:stage-catalog;DB_CLOSE_DELAY=-1","datasource.archive.url=jdbc:h2:mem:stage-archive;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
class StageTest {
    @Autowired WebApplicationContext context;
    @Autowired @Qualifier("springSecurityFilterChain") Filter security;
    @Autowired @Qualifier("appDataSource") DataSource source;
    @Autowired JwtTokenService tokens;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean com.imageaiplatform.stage.dao.StageDao stageDao;
    JdbcTemplate jdbc; MockMvc mvc; final ObjectMapper json=new ObjectMapper();
    String bearer(String user){return "Bearer "+tokens.issue(user).value();}
    @BeforeEach void setup(){
        jdbc=new JdbcTemplate(source);mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
        for(var table:new String[]{"stage_input_binding","stage_processor_edge","stage_output","stage_processor_node","stage_input","stage_version","stage","processor_input","processor_output","processor_version","processor","workspace_member","workspace","auth_user_role","auth_role_permission","auth_role","auth_user"})jdbc.update("DELETE FROM "+table);
        jdbc.update("INSERT INTO auth_role(role_code,display_name) VALUES('stage-editor','Stage editor')");
        jdbc.update("INSERT INTO auth_role_permission(role_code,permission_code) SELECT 'stage-editor',permission_code FROM auth_permission WHERE permission_code LIKE 'stage:definition:%'");
        for(var user:new String[]{"owner","member","outsider","unprivileged"}){
            jdbc.update("INSERT INTO auth_user(user_key,user_id,username,password_hash) VALUES(?,?,?,'unused')",user,user,user);
            if(!user.equals("unprivileged"))jdbc.update("INSERT INTO auth_user_role(user_key,role_code) VALUES(?,'stage-editor')",user);
        }
        jdbc.update("INSERT INTO workspace(workspace_id,name,owner_user_key) VALUES('a','A','owner'),('b','B','outsider')");
        for(var u:new String[]{"owner","member","unprivileged"})jdbc.update("INSERT INTO workspace_member(workspace_id,user_key,role_code,status,joined_at) VALUES('a',?,'MEMBER','ACTIVE',CURRENT_TIMESTAMP)",u);
        jdbc.update("INSERT INTO workspace_member(workspace_id,user_key,role_code,status,joined_at) VALUES('b','outsider','ADMIN','ACTIVE',CURRENT_TIMESTAMP)");
        for(var pair:new String[][]{{"p","a"},{"foreign","b"}}){
            jdbc.update("INSERT INTO processor(processor_id,workspace_id,name) VALUES(?,?,'처리')",pair[0],pair[1]);
            jdbc.update("INSERT INTO processor_version(processor_version_id,processor_id,version_no,status,execution_type,code_ref,entry_point,runtime_ref,contract_version,parameter_defaults_json) VALUES(?,?,1,'PUBLISHED','PYTHON_SCRIPT','fixed','main.py','python','1','{}')",pair[0],pair[0]);
            jdbc.update("INSERT INTO processor_input(processor_input_id,processor_version_id,port_name,required) VALUES(?,?,'in',TRUE)",pair[0]+"-in",pair[0]);
            jdbc.update("INSERT INTO processor_output(processor_output_id,processor_version_id,port_name) VALUES(?,?,'out')",pair[0]+"-out",pair[0]);
        }
    }
    JsonNode parse(String s)throws Exception{return json.readTree(s);}
    JsonNode create()throws Exception{return parse(mvc.perform(post("/api/stages").header("Authorization",bearer("owner")).contentType("application/json").content("{\"workspaceId\":\"a\",\"name\":\"전처리\"}")).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());}
    String path(JsonNode d){return "/api/stages/"+d.at("/stage/stageId").asText()+"/versions/"+d.at("/version/stageVersionId").asText();}
    String definition(long revision){return """
        {"schemaVersion":1,"expectedRevision":%d,"viewport":{"x":20,"y":30,"zoom":1.2},
        "inputs":[{"key":"images","name":"images","position":{"x":0,"y":50}}],
        "processorNodes":[{"key":"one","processorVersionId":"p","label":"첫 처리","position":{"x":200,"y":50},"parameters":{"width":224}},
        {"key":"two","processorVersionId":"p","label":"두번째 처리","position":{"x":500,"y":50},"parameters":{}}],
        "processorEdges":[{"sourceProcessorNodeKey":"one","sourcePort":"out","targetProcessorNodeKey":"two","targetPort":"in"}],
        "inputBindings":[{"inputKey":"images","targetProcessorNodeKey":"one","targetPort":"in"}],
        "outputs":[{"name":"result","sourceProcessorNodeKey":"two","sourcePort":"out","position":{"x":800,"y":50}}]}
        """.formatted(revision);}
    JsonNode save(JsonNode d,String body)throws Exception{return parse(mvc.perform(put(path(d)+"/definition").header("Authorization",bearer("owner")).contentType("application/json").content(body)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());}
    @Test void relationalRoundTripAuditAndPublishedCopy()throws Exception{
        var d=create();d=save(d,definition(0));
        assertThat(d.at("/definition/processorNodes").size()).isEqualTo(2);
        assertThat(d.at("/definition/processorEdges").size()).isEqualTo(1);
        assertThat(d.at("/definition/processorNodes/0/parameters/width").asInt()).isEqualTo(224);
        String nodeId=jdbc.queryForObject("SELECT processor_node_id FROM stage_processor_node WHERE client_key='one'",String.class);
        var createdAt=jdbc.queryForObject("SELECT created_at FROM stage_processor_node WHERE client_key='one'",Object.class);
        d=save(d,definition(1));assertThat(jdbc.queryForObject("SELECT processor_node_id FROM stage_processor_node WHERE client_key='one'",String.class)).isEqualTo(nodeId);
        assertThat(jdbc.queryForObject("SELECT created_at FROM stage_processor_node WHERE client_key='one'",Object.class)).isEqualTo(createdAt);
        mvc.perform(get(path(d)).header("Authorization",bearer("owner"))).andExpect(status().isOk()).andExpect(jsonPath("$.definition.viewport.zoom").value(1.2));
        mvc.perform(post(path(d)+"/publish").header("Authorization",bearer("owner")).contentType("application/json").content("{\"expectedRevision\":2}")).andExpect(status().isOk()).andExpect(jsonPath("$.version.status").value("PUBLISHED"));
        mvc.perform(put(path(d)+"/definition").header("Authorization",bearer("owner")).contentType("application/json").content(definition(3))).andExpect(status().isConflict());
        var next=parse(mvc.perform(post("/api/stages/"+d.at("/stage/stageId").asText()+"/versions").header("Authorization",bearer("owner")).contentType("application/json").content("{\"baseVersionId\":\""+d.at("/version/stageVersionId").asText()+"\"}")).andExpect(status().isCreated()).andExpect(jsonPath("$.version.versionNo").value(2)).andReturn().getResponse().getContentAsString());
        assertThat(next.at("/definition/processorNodes")).isEqualTo(d.at("/definition/processorNodes"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stage_processor_node",Integer.class)).isEqualTo(4);
    }
    @Test void rejectsInvalidGraphsAndKeepsExistingDefinition()throws Exception{
        var d=save(create(),definition(0));
        var invalid=java.util.List.of(
            definition(1).replace("\"sourcePort\":\"out\"","\"sourcePort\":\"missing\""),
            definition(1).replace("\"targetProcessorNodeKey\":\"one\"","\"targetProcessorNodeKey\":\"two\""),
            definition(1).replace("\"processorVersionId\":\"p\"","\"processorVersionId\":\"foreign\""),
            definition(1).replace("\"targetProcessorNodeKey\":\"two\"","\"targetProcessorNodeKey\":\"one\""));
        for(var body:invalid)mvc.perform(put(path(d)+"/definition").header("Authorization",bearer("owner")).contentType("application/json").content(body)).andExpect(status().isBadRequest());
        // Two nodes with a real cycle, no external binding.
        var cycle=(com.fasterxml.jackson.databind.node.ObjectNode)parse(definition(1));cycle.putArray("inputBindings");
        ((com.fasterxml.jackson.databind.node.ArrayNode)cycle.get("processorEdges")).add(parse("{\"sourceProcessorNodeKey\":\"two\",\"sourcePort\":\"out\",\"targetProcessorNodeKey\":\"one\",\"targetPort\":\"in\"}"));
        mvc.perform(put(path(d)+"/definition").header("Authorization",bearer("owner")).contentType("application/json").content(cycle.toString())).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT revision FROM stage_version",Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stage_processor_node",Integer.class)).isEqualTo(2);
        mvc.perform(put(path(d)+"/definition").header("Authorization",bearer("owner")).contentType("application/json").content(definition(0))).andExpect(status().isConflict());
    }
    @Test void permitsIncompleteDraftButRequiresCompletePublish()throws Exception{
        var d=create();mvc.perform(post(path(d)+"/publish").header("Authorization",bearer("owner")).contentType("application/json").content("{\"expectedRevision\":0}")).andExpect(status().isBadRequest());
        var partial=(com.fasterxml.jackson.databind.node.ObjectNode)parse(definition(0));partial.putArray("inputBindings");
        d=save(d,partial.toString());
        mvc.perform(post(path(d)+"/publish").header("Authorization",bearer("owner")).contentType("application/json").content("{\"expectedRevision\":1}")).andExpect(status().isBadRequest());
    }
    @Test void databaseFailureRollsBackFullReplacement()throws Exception{
        var d=save(create(),definition(0));
        String nodeId=jdbc.queryForObject("SELECT processor_node_id FROM stage_processor_node WHERE client_key='one'",String.class);
        org.mockito.Mockito.doThrow(new IllegalStateException("injected persistence failure")).when(stageDao).insertBindingRow(org.mockito.ArgumentMatchers.any());
        assertThatThrownBy(()->mvc.perform(put(path(d)+"/definition").header("Authorization",bearer("owner")).contentType("application/json").content(definition(1)))).hasRootCauseMessage("injected persistence failure");
        assertThat(jdbc.queryForObject("SELECT revision FROM stage_version",Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stage_input_binding",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT processor_node_id FROM stage_processor_node WHERE client_key='one'",String.class)).isEqualTo(nodeId);
    }
    @Test void enforcesAuthenticationPermissionMembershipAndManagement()throws Exception{
        mvc.perform(get("/api/stages?workspaceId=a")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/stages?workspaceId=a").header("Authorization",bearer("unprivileged"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/stages/processors?workspaceId=a").header("Authorization",bearer("outsider"))).andExpect(status().isForbidden());
        var d=create();mvc.perform(get(path(d)).header("Authorization",bearer("member"))).andExpect(status().isOk()).andExpect(jsonPath("$.canManage").value(false));
        mvc.perform(put(path(d)+"/definition").header("Authorization",bearer("member")).contentType("application/json").content(definition(0))).andExpect(status().isForbidden());
        mvc.perform(get(path(d)).header("Authorization",bearer("outsider"))).andExpect(status().isForbidden());
    }
}
