package com.imageaiplatform.pipeline;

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

@SpringBootTest(properties={"datasource.app.url=jdbc:h2:mem:pipeline-test;DB_CLOSE_DELAY=-1","datasource.audit.url=jdbc:h2:mem:pipeline-audit;DB_CLOSE_DELAY=-1","datasource.catalog.url=jdbc:h2:mem:pipeline-catalog;DB_CLOSE_DELAY=-1","datasource.archive.url=jdbc:h2:mem:pipeline-archive;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
class PipelineTest {
    @Autowired WebApplicationContext context;
    @Autowired @Qualifier("springSecurityFilterChain") Filter security;
    @Autowired @Qualifier("appDataSource") DataSource source;
    @Autowired JwtTokenService tokens;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean com.imageaiplatform.pipeline.dao.PipelineDao pipelineDao;
    JdbcTemplate jdbc; MockMvc mvc; final ObjectMapper json=new ObjectMapper();
    String bearer(String user){return "Bearer "+tokens.issue(user).value();}
    @BeforeEach void setup(){
        jdbc=new JdbcTemplate(source);mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
        for(var table:new String[]{"pipeline_input_binding","pipeline_stage_edge","pipeline_output","pipeline_stage_node","pipeline_input","pipeline_version","pipeline","stage_input_binding","stage_processor_edge","stage_output","stage_processor_node","stage_input","stage_version","stage","processor_input","processor_output","processor_version","processor","workspace_member","workspace","auth_user_role","auth_role_permission","auth_role","auth_user"})jdbc.update("DELETE FROM "+table);
        jdbc.update("INSERT INTO auth_role(role_code,display_name) VALUES('pipeline-editor','Pipeline editor')");
        jdbc.update("INSERT INTO auth_role_permission(role_code,permission_code) SELECT 'pipeline-editor',permission_code FROM auth_permission WHERE permission_code LIKE 'pipeline:definition:%'");
        for(var user:new String[]{"owner","member","outsider","unprivileged"}){
            jdbc.update("INSERT INTO auth_user(user_key,user_id,username,password_hash) VALUES(?,?,?,'unused')",user,user,user);
            if(!user.equals("unprivileged"))jdbc.update("INSERT INTO auth_user_role(user_key,role_code) VALUES(?,'pipeline-editor')",user);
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
        for(var pair:new String[][]{{"p","a"},{"foreign","b"}}){
            jdbc.update("INSERT INTO stage(stage_id,workspace_id,name,created_by) VALUES(?,?,'공개 스테이지','owner')",pair[0],pair[1]);
            jdbc.update("INSERT INTO stage_version(stage_version_id,stage_id,version_no,status,revision,viewport_x,viewport_y,viewport_zoom) VALUES(?,?,1,'PUBLISHED',1,0,0,1)",pair[0],pair[0]);
            jdbc.update("INSERT INTO stage_processor_node(processor_node_id,stage_version_id,client_key,processor_version_id,label,position_x,position_y,parameters_json) VALUES(?,?, 'inner',?,'내부',0,0,'{}')",pair[0]+"-node",pair[0],pair[0]);
            jdbc.update("INSERT INTO stage_input(stage_input_id,stage_version_id,input_name,position_x,position_y) VALUES(?,?,'in',0,0)",pair[0]+"-in",pair[0]);
            jdbc.update("INSERT INTO stage_input_binding(binding_id,stage_input_id,target_processor_node_id,target_processor_input_id) VALUES(?,?,?,?)",pair[0]+"-binding",pair[0]+"-in",pair[0]+"-node",pair[0]+"-in");
            jdbc.update("INSERT INTO stage_output(stage_output_id,stage_version_id,output_name,source_processor_node_id,source_processor_output_id,position_x,position_y) VALUES(?,?,'out',?,?,0,0)",pair[0]+"-out",pair[0],pair[0]+"-node",pair[0]+"-out");
        }
        jdbc.update("INSERT INTO stage_version(stage_version_id,stage_id,version_no,status,revision,viewport_x,viewport_y,viewport_zoom) VALUES('draft-only','p',2,'DRAFT',0,0,0,1)");

    }
    JsonNode parse(String s)throws Exception{return json.readTree(s);}
    JsonNode create()throws Exception{return parse(mvc.perform(post("/api/pipelines").header("Authorization",bearer("owner")).contentType("application/json").content("{\"workspaceId\":\"a\",\"name\":\"전처리\"}")).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());}
    String path(JsonNode d){return "/api/pipelines/"+d.at("/pipeline/pipelineId").asText()+"/versions/"+d.at("/version/pipelineVersionId").asText();}
    String definition(long revision){return """
        {"schemaVersion":1,"expectedRevision":%d,"viewport":{"x":20,"y":30,"zoom":1.2},
        "inputs":[{"key":"images","name":"images","position":{"x":0,"y":50}}],
        "stageNodes":[{"key":"one","stageVersionId":"p","label":"첫 처리","position":{"x":200,"y":50}},
        {"key":"two","stageVersionId":"p","label":"두번째 처리","position":{"x":500,"y":50}}],
        "stageEdges":[{"sourceStageNodeKey":"one","sourcePort":"out","targetStageNodeKey":"two","targetPort":"in"}],
        "inputBindings":[{"inputKey":"images","targetStageNodeKey":"one","targetPort":"in"}],
        "outputs":[{"name":"result","sourceStageNodeKey":"two","sourcePort":"out","position":{"x":800,"y":50}}]}
        """.formatted(revision);}
    JsonNode save(JsonNode d,String body)throws Exception{return parse(mvc.perform(put(path(d)+"/definition").header("Authorization",bearer("owner")).contentType("application/json").content(body)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());}
    @Test void relationalRoundTripAuditAndPublishedCopy()throws Exception{
        var d=create();d=save(d,definition(0));
        assertThat(d.at("/definition/stageNodes").size()).isEqualTo(2);
        assertThat(d.at("/definition/stageEdges").size()).isEqualTo(1);
        assertThat(d.at("/definition/stageNodes/0/label").asText()).isEqualTo("첫 처리");
        String nodeId=jdbc.queryForObject("SELECT stage_node_id FROM pipeline_stage_node WHERE client_key='one'",String.class);
        var createdAt=jdbc.queryForObject("SELECT created_at FROM pipeline_stage_node WHERE client_key='one'",Object.class);
        d=save(d,definition(1));assertThat(jdbc.queryForObject("SELECT stage_node_id FROM pipeline_stage_node WHERE client_key='one'",String.class)).isEqualTo(nodeId);
        assertThat(jdbc.queryForObject("SELECT created_at FROM pipeline_stage_node WHERE client_key='one'",Object.class)).isEqualTo(createdAt);
        mvc.perform(get(path(d)).header("Authorization",bearer("owner"))).andExpect(status().isOk()).andExpect(jsonPath("$.definition.viewport.zoom").value(1.2));
        mvc.perform(post(path(d)+"/publish").header("Authorization",bearer("owner")).contentType("application/json").content("{\"expectedRevision\":2}")).andExpect(status().isOk()).andExpect(jsonPath("$.version.status").value("PUBLISHED"));
        mvc.perform(put(path(d)+"/definition").header("Authorization",bearer("owner")).contentType("application/json").content(definition(3))).andExpect(status().isConflict());
        var next=parse(mvc.perform(post("/api/pipelines/"+d.at("/pipeline/pipelineId").asText()+"/versions").header("Authorization",bearer("owner")).contentType("application/json").content("{\"baseVersionId\":\""+d.at("/version/pipelineVersionId").asText()+"\"}")).andExpect(status().isCreated()).andExpect(jsonPath("$.version.versionNo").value(2)).andReturn().getResponse().getContentAsString());
        assertThat(next.at("/definition/stageNodes")).isEqualTo(d.at("/definition/stageNodes"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pipeline_stage_node",Integer.class)).isEqualTo(4);
    }
    @Test void copiesPublishedGraphIntoIndependentDrafts()throws Exception{
        var initial=parse(mvc.perform(post("/api/pipelines").header("Authorization",bearer("owner")).contentType("application/json")
                .content("{\"workspaceId\":\"a\",\"name\":\"전처리\",\"description\":\"최초 설명\"}"))
                .andExpect(jsonPath("$.version.description").value("최초 설명")).andReturn().getResponse().getContentAsString());
        var d=save(initial,definition(0).replaceFirst("\\{","{\"versionDescription\":\"공개 설명\","));
        mvc.perform(post(path(d)+"/publish").header("Authorization",bearer("owner")).contentType("application/json")
                .content("{\"expectedRevision\":1}")).andExpect(status().isOk());
        d=parse(mvc.perform(get(path(d)).header("Authorization",bearer("owner"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        var url="/api/pipelines/"+d.at("/pipeline/pipelineId").asText()+"/versions";
        var body="{\"baseVersionId\":\""+d.at("/version/pipelineVersionId").asText()+"\"}";
        for(int i=2;i<=3;i++){
            var copy=parse(mvc.perform(post(url).header("Authorization",bearer("owner")).contentType("application/json").content(body))
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.version.versionNo").value(i))
                    .andExpect(jsonPath("$.version.status").value("DRAFT")).andReturn().getResponse().getContentAsString());
            assertThat(copy.at("/version/description").asText()).isEqualTo("공개 설명");
            assertThat(copy.at("/pipeline/description").asText()).isEqualTo("최초 설명");
            for(var field:java.util.List.of("stageNodes","stageEdges","inputs","inputBindings","outputs","viewport"))
                assertThat(copy.at("/definition/"+field)).isEqualTo(d.at("/definition/"+field));
            if(i==2)save(copy,definition(0).replace("첫 처리","편집본"));
        }
        assertThat(jdbc.queryForList("SELECT n.label FROM pipeline_stage_node n JOIN pipeline_version v ON v.pipeline_version_id=n.pipeline_version_id WHERE n.client_key='one' ORDER BY v.version_no",String.class))
                .containsExactly("첫 처리","편집본","첫 처리");
    }
    @Test void rejectsInvalidGraphsAndKeepsExistingDefinition()throws Exception{
        var d=save(create(),definition(0));
        var invalid=java.util.List.of(
            definition(1).replace("\"sourcePort\":\"out\"","\"sourcePort\":\"missing\""),
            definition(1).replace("\"targetStageNodeKey\":\"one\"","\"targetStageNodeKey\":\"two\""),
            definition(1).replace("\"stageVersionId\":\"p\"","\"stageVersionId\":\"foreign\""),
            definition(1).replace("\"stageVersionId\":\"p\"","\"stageVersionId\":\"draft-only\""),
            definition(1).replace("\"targetStageNodeKey\":\"two\"","\"targetStageNodeKey\":\"one\""));
        for(var body:invalid)mvc.perform(put(path(d)+"/definition").header("Authorization",bearer("owner")).contentType("application/json").content(body)).andExpect(status().isBadRequest());
        // Two nodes with a real cycle, no external binding.
        var cycle=(com.fasterxml.jackson.databind.node.ObjectNode)parse(definition(1));cycle.putArray("inputBindings");
        ((com.fasterxml.jackson.databind.node.ArrayNode)cycle.get("stageEdges")).add(parse("{\"sourceStageNodeKey\":\"two\",\"sourcePort\":\"out\",\"targetStageNodeKey\":\"one\",\"targetPort\":\"in\"}"));
        mvc.perform(put(path(d)+"/definition").header("Authorization",bearer("owner")).contentType("application/json").content(cycle.toString())).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT revision FROM pipeline_version",Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pipeline_stage_node",Integer.class)).isEqualTo(2);
        mvc.perform(put(path(d)+"/definition").header("Authorization",bearer("owner")).contentType("application/json").content(definition(0))).andExpect(status().isConflict());
    }
    @Test void catalogExposesOnlyPublicStagesAndUsesTheirExternalPorts()throws Exception{
        mvc.perform(get("/api/pipelines/stages?workspaceId=a").header("Authorization",bearer("owner"))).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].stageVersionId").value("p"))
            .andExpect(jsonPath("$[0].inputs[0].portName").value("in")).andExpect(jsonPath("$[0].inputs[0].required").value(true));
        var d=save(create(),definition(0));
        jdbc.update("UPDATE stage_version SET status='PUBLISHED' WHERE stage_version_id='draft-only'");
        mvc.perform(get(path(d)).header("Authorization",bearer("owner"))).andExpect(status().isOk())
            .andExpect(jsonPath("$.definition.stageNodes[0].stageVersionId").value("p"));
    }
    @Test void permitsIncompleteDraftButRequiresCompletePublish()throws Exception{
        var d=create();mvc.perform(post(path(d)+"/publish").header("Authorization",bearer("owner")).contentType("application/json").content("{\"expectedRevision\":0}")).andExpect(status().isBadRequest());
        var partial=(com.fasterxml.jackson.databind.node.ObjectNode)parse(definition(0));partial.putArray("inputBindings");
        d=save(d,partial.toString());
        mvc.perform(post(path(d)+"/publish").header("Authorization",bearer("owner")).contentType("application/json").content("{\"expectedRevision\":1}")).andExpect(status().isBadRequest());
    }
    @Test void databaseFailureRollsBackFullReplacement()throws Exception{
        var d=save(create(),definition(0));
        String nodeId=jdbc.queryForObject("SELECT stage_node_id FROM pipeline_stage_node WHERE client_key='one'",String.class);
        org.mockito.Mockito.doThrow(new IllegalStateException("injected persistence failure")).when(pipelineDao).insertBindingRow(org.mockito.ArgumentMatchers.any());
        assertThatThrownBy(()->mvc.perform(put(path(d)+"/definition").header("Authorization",bearer("owner")).contentType("application/json").content(definition(1)))).hasRootCauseMessage("injected persistence failure");
        assertThat(jdbc.queryForObject("SELECT revision FROM pipeline_version",Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pipeline_input_binding",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT stage_node_id FROM pipeline_stage_node WHERE client_key='one'",String.class)).isEqualTo(nodeId);
    }
    @Test void enforcesAuthenticationPermissionMembershipAndManagement()throws Exception{
        mvc.perform(get("/api/pipelines?workspaceId=a")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/pipelines?workspaceId=a").header("Authorization",bearer("unprivileged"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/pipelines/stages?workspaceId=a").header("Authorization",bearer("outsider"))).andExpect(status().isForbidden());
        var d=create();mvc.perform(get(path(d)).header("Authorization",bearer("member"))).andExpect(status().isOk()).andExpect(jsonPath("$.canManage").value(false));
        mvc.perform(put(path(d)+"/definition").header("Authorization",bearer("member")).contentType("application/json").content(definition(0))).andExpect(status().isForbidden());
        mvc.perform(get(path(d)).header("Authorization",bearer("outsider"))).andExpect(status().isForbidden());
    }
}
