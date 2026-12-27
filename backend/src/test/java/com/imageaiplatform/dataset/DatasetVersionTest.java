package com.imageaiplatform.dataset;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.imageaiplatform.auth.service.JwtTokenService;
import com.imageaiplatform.dataset.dao.DatasetLabelDao;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot.Assignment;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot.Image;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot.Version;
import com.imageaiplatform.dataset.service.DatasetVersionService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.Filter;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest(properties={
    "datasource.app.url=jdbc:h2:mem:dataset-version-test;DB_CLOSE_DELAY=-1",
    "datasource.audit.url=jdbc:h2:mem:dataset-version-audit;DB_CLOSE_DELAY=-1",
    "datasource.catalog.url=jdbc:h2:mem:dataset-version-catalog;DB_CLOSE_DELAY=-1",
    "datasource.archive.url=jdbc:h2:mem:dataset-version-archive;DB_CLOSE_DELAY=-1"
})
@ActiveProfiles("test")
class DatasetVersionTest {
    static final Path ROOT=Path.of("target","dataset-version-"+UUID.randomUUID()).toAbsolutePath();
    @DynamicPropertySource static void storage(DynamicPropertyRegistry registry) {
        registry.add("app.storage.images.directory",()->ROOT.toString());
        registry.add("app.storage.files.directory",()->ROOT.toString());
    }
    @Autowired WebApplicationContext context;
    @Autowired @Qualifier("springSecurityFilterChain") Filter security;
    @Autowired @Qualifier("appDataSource") DataSource source;
    @Autowired @Qualifier("appTransactionManager") PlatformTransactionManager transactions;
    @Autowired JwtTokenService tokens;
    @Autowired DatasetLabelDao labelDao;
    @Autowired DatasetVersionService service;
    JdbcTemplate jdbc;MockMvc mvc;byte[] png;
    final ObjectMapper json=new ObjectMapper();
    String bearer(String user){return "Bearer "+tokens.issue(user).value();}
    @BeforeEach void setup() throws Exception {
        jdbc=new JdbcTemplate(source);mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(security).build();
        for(String table:new String[]{"dataset_image_label","dataset_label_image","dataset_label_definition","dataset_label_version","dataset_version_draft","dataset_version_image","dataset_version_file","dataset_version","dataset_image_history","dataset_image","dataset_file_history","dataset_file","dataset","workspace_member","workspace","auth_user_role","auth_role_permission","auth_role","auth_user"})jdbc.update("DELETE FROM "+table);
        jdbc.update("INSERT INTO auth_role(role_code,display_name) VALUES('manager','Manager'),('file-reader','File reader')");
        for(String code:new String[]{"dataset:version:create","dataset:version:read","dataset:version:restore","dataset:image:upload","dataset:image:update","dataset:image:delete","dataset:image:read","dataset:file:upload","dataset:file:update","dataset:file:delete","dataset:file:read","dataset:item:delete"})jdbc.update("INSERT INTO auth_role_permission(role_code,permission_code) VALUES('manager',?)",code);
        jdbc.update("INSERT INTO auth_role_permission(role_code,permission_code) VALUES('file-reader','dataset:file:read')");
        for(String user:new String[]{"creator","member","outsider","no-permission"}){
            jdbc.update("INSERT INTO auth_user(user_key,user_id,username,password_hash) VALUES(?,?,?,'unused')",user,"login-"+user,"이름-"+user);
            jdbc.update("INSERT INTO auth_user_role(user_key,role_code) VALUES(?,?)",user,user.equals("no-permission")?"file-reader":"manager");
        }
        jdbc.update("INSERT INTO workspace(workspace_id,name,owner_user_key) VALUES('a','Space A','creator'),('b','Space B','outsider')");
        for(String user:new String[]{"creator","member","no-permission"})jdbc.update("INSERT INTO workspace_member(workspace_id,user_key,role_code,status,joined_at) VALUES('a',?,'MEMBER','ACTIVE',CURRENT_TIMESTAMP)",user);
        jdbc.update("INSERT INTO workspace_member(workspace_id,user_key,role_code,status,joined_at) VALUES('b','outsider','ADMIN','ACTIVE',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO dataset(dataset_id,name,description,workspace_id,created_by) VALUES('d','원본 이름','원본 설명','a','creator'),('empty','Empty',NULL,'a','creator'),('foreign','Foreign',NULL,'b','outsider')");
        var output=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(2,2,BufferedImage.TYPE_INT_RGB),"png",output);png=output.toByteArray();
    }
    JsonNode parse(String value)throws Exception{return json.readTree(value);}
    JsonNode upload(String kind,String name,byte[] bytes,boolean replace,String description)throws Exception{
        return parse(mvc.perform(multipart("/api/datasets/d/"+kind).file(new MockMultipartFile("file",name,kind.equals("images")?"image/png":"application/octet-stream",bytes))
                .param("replaceExisting",String.valueOf(replace)).param("description",description).header("Authorization",bearer("creator"))).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }
    JsonNode version(String dataset)throws Exception{
        return parse(mvc.perform(post("/api/datasets/{id}/versions",dataset).header("Authorization",bearer("creator")).contentType("application/json").content("{\"changeNote\":\"첫 스냅샷\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }
    @Test void additionalDescriptionsAreIndependentAndRejectStaleWrites() throws Exception {
        var image = upload("images", "a.png", png, false, "original image").get("imageId").asText();
        var file = upload("files", "a.csv", new byte[]{1}, false, "original file").get("fileId").asText();
        var snapshot = version("d");
        var base = "/api/datasets/d/versions/" + snapshot.get("versionId").asText();
        var creator = bearer("creator");
        var entries = parse(mvc.perform(get(base + "/entries").header("Authorization", creator))
                .andReturn().getResponse().getContentAsString());
        var paths = List.of("", "/files/" + file, "/images/" + image);
        for (int i = 0; i < paths.size(); i++) {
            var path = base + paths.get(i) + "/additional-description";
            var time = (i == 0 ? snapshot : entries.get(i - 1)).get("updatedAt").asText();
            var body = "{\"additionalDescription\":\"note " + i + "\",\"updatedAt\":\"" + time + "\"}";
            mvc.perform(put(path).header("Authorization", bearer("member")).contentType("application/json").content(body))
                    .andExpect(status().isForbidden());
            var saved = parse(mvc.perform(put(path).header("Authorization", creator).contentType("application/json").content(body))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.updatedBy").value("creator"))
                    .andReturn().getResponse().getContentAsString());
            assertThat(saved.get("updatedAt").asText()).isNotEqualTo(time);
            mvc.perform(put(path).header("Authorization", creator).contentType("application/json").content(body.replace("note", "stale")))
                    .andExpect(status().isConflict());
        }
        mvc.perform(get(base).header("Authorization", creator)).andExpect(jsonPath("$.additionalDescription").value("note 0"))
                .andExpect(jsonPath("$.description").value("원본 설명")).andExpect(jsonPath("$.changeNote").value("첫 스냅샷"));
        mvc.perform(get(base + "/entries").header("Authorization", creator))
                .andExpect(jsonPath("$[0].additionalDescription").value("note 1")).andExpect(jsonPath("$[0].description").value("original file"))
                .andExpect(jsonPath("$[1].additionalDescription").value("note 2")).andExpect(jsonPath("$[1].description").value("original image"));
    }

    @Test void labelSetsCanBeCreatedAndEditedWithinTheirDataset() throws Exception {
        var path = "/api/datasets/d/label-sets";
        var creator = bearer("creator");
        var member = bearer("member");
        var body = "{\"name\":\"외관 검사\",\"labels\":[\"스크래치\",\"찍힘\"]}";
        mvc.perform(post(path).header("Authorization", member).contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        var created = parse(mvc.perform(post(path).header("Authorization", creator).contentType("application/json")
                .content(body)).andExpect(status().isCreated()).andExpect(jsonPath("$.labels[0]").value("스크래치"))
                .andReturn().getResponse().getContentAsString());
        var id = created.get("labelSetId").asText();
        mvc.perform(post(path).header("Authorization", creator).contentType("application/json").content(body))
                .andExpect(status().isConflict());
        var revised = """
                {"name":"정밀 검사","labels":["오염"],"settings":{"오염":{"displayName":"표면 오염","color":"#1080fa",
                "description":"이물질","attributes":[{"name":"등급","type":"SELECT","options":["A","B"],
                "defaultValue":"B","required":true}]}}}
                """;
        for (var invalid : List.of(revised.replace("#1080fa", "blue"), revised.replace("\"A\",\"B\"", "\"A\""))) {
            mvc.perform(put(path + "/{id}", id).header("Authorization", creator)
                    .contentType("application/json").content(invalid)).andExpect(status().isBadRequest());
        }
        mvc.perform(put("/api/datasets/empty/label-sets/{id}", id).header("Authorization", creator)
                .contentType("application/json").content(revised)).andExpect(status().isNotFound());
        mvc.perform(put(path + "/{id}", id).header("Authorization", creator).contentType("application/json")
                .content(revised)).andExpect(status().isOk()).andExpect(jsonPath("$.labelSetId").value(id));
        mvc.perform(get(path).header("Authorization", member)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("정밀 검사")).andExpect(jsonPath("$[0].labels[0]").value("오염"))
                .andExpect(jsonPath("$[0].settings.오염.displayName").value("표면 오염"))
                .andExpect(jsonPath("$[0].settings.오염.color").value("#1080fa"))
                .andExpect(jsonPath("$[0].settings.오염.attributes[0].defaultValue").value("B"));
        mvc.perform(get(path).header("Authorization", bearer("outsider"))).andExpect(status().isForbidden());
    }

    @Test void labelBatchRollback() throws Exception {
        var imageId = upload("images", "batch.png", png, false, "").get("imageId").asText();
        var versionId = version("d").get("versionId").asText();
        var names = IntStream.range(0, 2000).mapToObj(i -> "L" + i).toList();
        var assignments = names.stream().map(name -> new Assignment(name, null)).toList();
        var version = new Version("batch", 1, "batch", OffsetDateTime.now());
        var snapshot = new DatasetLabelSnapshot(version, names,
                List.of(new Image(imageId, null, assignments)), Map.of(), null);
        var tx = new TransactionTemplate(transactions);

        // 마지막 배치의 중복 키 오류가 앞서 flush된 정의와 일반 세션의 버전 행까지 취소해야 한다.
        var invalid = new ArrayList<>(assignments);
        invalid.add(assignments.getFirst());
        var broken = new DatasetLabelSnapshot(version, names,
                List.of(new Image(imageId, null, invalid)), Map.of(), null);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> labelDao.insert(versionId, broken, "creator")))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(labelDao.find(versionId, "batch")).isNull();

        tx.executeWithoutResult(s -> {
            labelDao.insert(versionId, snapshot, "creator");
            assertThat(labelDao.find(versionId, "batch").images().getFirst().labels()).hasSize(2000);
        });
        var empty = new DatasetLabelSnapshot(version, List.of(),
                List.of(new Image(imageId, null, List.of())), Map.of(), null);
        tx.executeWithoutResult(s -> {
            labelDao.overwrite(versionId, snapshot, empty, OffsetDateTime.now(), "member");
            assertThat(labelDao.find(versionId, "batch").images().getFirst().labels()).isEmpty();
            s.setRollbackOnly();
        });
        assertThat(labelDao.find(versionId, "batch").images().getFirst().labels()).hasSize(2000);
    }

    @Test void overwritesOnlyTheSelectedLabelVersion() throws Exception {
        jdbc.update("""
                INSERT INTO dataset_label_set (label_set_id, dataset_id, name, labels_json, created_at, updated_at, created_by, updated_by)
                VALUES ('set1','d','첫 세트','["기존","유지"]',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'creator','creator'),
                       ('set2','d','새 세트','["신규","유지"]',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'creator','creator'),
                       ('outside','empty','다른 데이터셋','["신규"]',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'creator','creator')
                """);
        var imageId = upload("images", "overwrite.png", png, false, "").get("imageId").asText();
        var path = "/api/datasets/d/versions/" + version("d").get("versionId").asText() + "/label-versions";
        var creator = bearer("creator");
        var initial = """
                {"name":"초기 검사","labelSetId":"set1","labels":["기존","유지"],"images":[{"imageId":"%s","labels":[{"name":"기존"},{"name":"유지"}]}]}
                """.formatted(imageId);
        var created = parse(mvc.perform(post(path).header("Authorization", creator).contentType("application/json")
                .content(initial.replace("\"labelSetId\":\"set1\",", ""))).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        var other = parse(mvc.perform(post(path).header("Authorization", creator).contentType("application/json")
                .content(initial)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        var currentPath = path + "/" + created.get("labelVersionId").asText();
        var beforeSave = parse(mvc.perform(get(currentPath).header("Authorization", creator))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(beforeSave.path("labelSetId").isNull()).isTrue();
        var edited = """
                {"labelSetId":"set2","labels":["신규","유지"],"settings":{"유지":{"color":"#fedcba","attributes":[
                {"name":"level","type":"NUMBER","required":true,"options":[]}]},"신규":{"color":"#abcdef","attributes":[]}},
                "images":[{"imageId":"%s","labels":[{"name":"신규"},
                {"name":"유지","attributesJson":%s}]}]}
                """.formatted(imageId, json.writeValueAsString("{\"level\":2}"));
        mvc.perform(put(currentPath).header("Authorization", bearer("member")).contentType("application/json")
                .content(edited)).andExpect(status().isForbidden());
        mvc.perform(put(currentPath).header("Authorization", creator).contentType("application/json")
                .content(edited.replace("set2", "outside"))).andExpect(status().isBadRequest());
        mvc.perform(put(currentPath).header("Authorization", creator).contentType("application/json")
                .content(edited.replace("\"name\":\"level\"", "\"name\":\"other\""))).andExpect(status().isBadRequest());
        var rejected = parse(mvc.perform(get(currentPath).header("Authorization", creator))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(rejected).isEqualTo(beforeSave);
        mvc.perform(put(currentPath).header("Authorization", creator).contentType("application/json")
                .content(edited)).andExpect(status().isOk()).andExpect(jsonPath("$.versionNumber").value(1))
                .andExpect(jsonPath("$.createdAt").value(created.get("createdAt").asText()));
        var savedMapping = parse(mvc.perform(get(currentPath).header("Authorization", creator)).andExpect(status().isOk())
                .andExpect(jsonPath("$.labelSetId").value("set2"))
                .andExpect(jsonPath("$.labels[0]").value("신규"))
                .andExpect(jsonPath("$.settings.유지.attributes[0].required").value(true))
                .andExpect(jsonPath("$.settings.신규.color").value("#abcdef"))
                .andExpect(jsonPath("$.images[0].labels[1].attributesJson").value("{\"level\":2}"))
                .andReturn().getResponse().getContentAsString());
        mvc.perform(put(currentPath).header("Authorization", creator).contentType("application/json")
                .content(edited.replace("set2", "set1"))).andExpect(status().isOk());
        var changedSelection = parse(mvc.perform(get(currentPath).header("Authorization", creator))
                .andExpect(status().isOk()).andExpect(jsonPath("$.labelSetId").value("set1"))
                .andReturn().getResponse().getContentAsString());
        for (var field : List.of("version", "labels", "settings", "images")) {
            assertThat(changedSelection.get(field)).isEqualTo(savedMapping.get(field));
        }
        mvc.perform(get(path + "/" + other.get("labelVersionId").asText()).header("Authorization", creator))
                .andExpect(status().isOk()).andExpect(jsonPath("$.labels[0]").value("기존"))
                .andExpect(jsonPath("$.labelSetId").value("set1"));
        mvc.perform(get(path).header("Authorization", creator)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test void deletesOnlySelectedLabelVersionAndPreservesItsHistory() throws Exception {
        var imageId = upload("images", "delete-label.png", png, false, "").get("imageId").asText();
        var path = "/api/datasets/d/versions/" + version("d").get("versionId").asText() + "/label-versions";
        var creator = bearer("creator");
        var request = """
                {"name":"검사","labels":["양호"],"images":[{"imageId":"%s","labels":[{"name":"양호"}]}]}
                """.formatted(imageId);
        var kept = parse(mvc.perform(post(path).header("Authorization", creator).contentType("application/json")
                .content(request)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        var removed = parse(mvc.perform(post(path).header("Authorization", creator).contentType("application/json")
                .content(request)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        var id = removed.get("labelVersionId").asText();
        var selectedPath = path + "/" + id;
        mvc.perform(delete(selectedPath).header("Authorization", bearer("member"))).andExpect(status().isForbidden());
        mvc.perform(delete(selectedPath).header("Authorization", creator)).andExpect(status().isNoContent());
        mvc.perform(delete(selectedPath).header("Authorization", creator)).andExpect(status().isNotFound());
        mvc.perform(get(selectedPath).header("Authorization", creator)).andExpect(status().isNotFound());
        mvc.perform(put(selectedPath).header("Authorization", creator).contentType("application/json")
                .content(request.replace("\"name\":\"검사\",", ""))).andExpect(status().isNotFound());
        mvc.perform(get(path).header("Authorization", creator)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].labelVersionId").value(kept.get("labelVersionId").asText()));
        assertThat(jdbc.queryForObject("SELECT is_deleted FROM dataset_label_version WHERE label_version_id = ?", Boolean.class, id))
                .isTrue();
        assertThat(jdbc.queryForObject("SELECT updated_by FROM dataset_label_version WHERE label_version_id = ?", String.class, id))
                .isEqualTo("creator");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dataset_image_label WHERE label_version_id = ?", Integer.class, id))
                .isEqualTo(1);
        mvc.perform(post(path).header("Authorization", creator).contentType("application/json")
                .content(request)).andExpect(status().isCreated()).andExpect(jsonPath("$.versionNumber").value(3));
    }

    @Test void labelVersionsPreserveAllImagesAndIndependentAssignments() throws Exception {
        String labeled = upload("images", "a.png", png, false, "").get("imageId").asText();
        String unlabeled = upload("images", "b.png", png, false, "").get("imageId").asText();
        String path = "/api/datasets/d/versions/" + version("d").get("versionId").asText() + "/label-versions";
        var request = json.createObjectNode();
        request.put("name", "1차 검사");
        request.putArray("labels").add("스크래치").add("찍힘");
        var image = request.putArray("images").addObject();
        image.put("imageId", labeled).put("attributesJson", "{\"각도\":\"측면\"}");
        var assigned = image.putArray("labels");
        assigned.addObject().put("name", "스크래치").put("attributesJson", "{\"심각도\":\"높음\"}");
        assigned.addObject().put("name", "찍힘");
        var creator = bearer("creator");
        mvc.perform(post(path).header("Authorization", bearer("member")).contentType("application/json")
                .content(request.toString())).andExpect(status().isForbidden());
        var first = parse(mvc.perform(post(path).header("Authorization", creator).contentType("application/json")
                .content(request.toString())).andExpect(status().isCreated())
                .andExpect(jsonPath("$.versionNumber").value(1)).andReturn().getResponse().getContentAsString());

        assigned.addObject().put("name", "찍힘");
        mvc.perform(post(path).header("Authorization", creator).contentType("application/json")
                .content(request.toString())).andExpect(status().isBadRequest());
        assigned.removeAll();
        image.put("imageId", "outside");
        mvc.perform(post(path).header("Authorization", creator).contentType("application/json")
                .content(request.toString())).andExpect(status().isBadRequest());
        image.put("imageId", labeled);
        mvc.perform(post(path).header("Authorization", creator).contentType("application/json")
                .content(request.toString())).andExpect(status().isCreated()).andExpect(jsonPath("$.versionNumber").value(2));

        mvc.perform(get(path).header("Authorization", bearer("outsider"))).andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization", bearer("no-permission"))).andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization", bearer("member")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        var snapshot = parse(mvc.perform(get(path + "/" + first.get("labelVersionId").asText())
                .header("Authorization", bearer("member"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(snapshot.get("images")).hasSize(2);
        for (var item : snapshot.get("images")) {
            if (item.get("imageId").asText().equals(labeled)) {
                assertThat(item.get("attributesJson").asText()).isEqualTo("{\"각도\":\"측면\"}");
                assertThat(item.get("labels")).hasSize(2);
                var scratch = item.get("labels").get(0);
                assertThat(scratch.get("name").asText()).isEqualTo("스크래치");
                assertThat(scratch.get("attributesJson").asText()).isEqualTo("{\"심각도\":\"높음\"}");
            } else {
                assertThat(item.get("imageId").asText()).isEqualTo(unlabeled);
                assertThat(item.get("labels")).isEmpty();
            }
        }
    }

    @Test void editsInitialDraftBeforePublishingVersionOne() throws Exception {
        var token = bearer("creator");
        var path = "/api/datasets/empty/versions";
        var draft = parse(mvc.perform(post(path + "/drafts").header("Authorization", token)
                        .contentType("application/json").content("{\"changeNote\":\"준비\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.changeNote").value("준비"))
                .andExpect(jsonPath("$.baseVersionId").isEmpty()).andExpect(jsonPath("$.baseVersionNumber").isEmpty())
                .andReturn().getResponse().getContentAsString());
        var id = draft.get("draftId").asText();
        var working = draft.get("workingDatasetId").asText();
        assertThat(working).isNotEqualTo("empty");
        mvc.perform(post(path + "/drafts").header("Authorization", token).contentType("application/json").content("{}"))
                .andExpect(status().isConflict());
        mvc.perform(multipart("/api/datasets/{id}/images", working)
                .file(new MockMultipartFile("file", "first.png", "image/png", png))
                .header("Authorization", token)).andExpect(status().isCreated());
        mvc.perform(multipart("/api/datasets/{id}/files", working)
                .file(new MockMultipartFile("file", "data.csv", "application/octet-stream", new byte[]{1}))
                .header("Authorization", token)).andExpect(status().isCreated());
        mvc.perform(put(path + "/drafts/" + id).header("Authorization", token)
                .contentType("application/json").content("{\"name\":\"작업 중\"}")).andExpect(status().isOk());
        mvc.perform(get(path + "/drafts").header("Authorization", token))
                .andExpect(jsonPath("$[0].name").value("작업 중")).andExpect(jsonPath("$[0].imageCount").value(1))
                .andExpect(jsonPath("$[0].fileCount").value(1));
        mvc.perform(get(path).header("Authorization", token)).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post(path + "/drafts/" + id + "/publish").header("Authorization", token)
                        .contentType("application/json").content("{}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.versionNumber").value(1))
                .andExpect(jsonPath("$.imageCount").value(1)).andExpect(jsonPath("$.fileCount").value(1));
        mvc.perform(get(path + "/drafts").header("Authorization", token)).andExpect(jsonPath("$.length()").value(0));
    }

    @Test void keepsNamedDraftsIndependentAndPublishesOnlyTheSelectedDraft() throws Exception {
        var token = bearer("creator");
        var parent = upload("files", "a.csv", new byte[]{1}, false, "base").get("fileId").asText();
        upload("images", "a.png", png, false, "base image");
        var base = version("d").get("versionId").asText();
        var draftsPath = "/api/datasets/d/versions/drafts";
        String[] ids = new String[2];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = parse(mvc.perform(post("/api/datasets/d/versions/{id}/drafts", base).header("Authorization", token)
                    .contentType("application/json").content("{}")).andExpect(status().isCreated())
                    .andReturn().getResponse().getContentAsString()).get("draftId").asText();
            mvc.perform(put(draftsPath + "/{id}", ids[i]).header("Authorization", token)
                    .contentType("application/json").content("{\"name\":\"작업 " + i + "\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("작업 " + i));
        }
        mvc.perform(multipart("/api/datasets/{id}/files", ids[0])
                .file(new MockMultipartFile("file", "a.csv", "application/octet-stream", new byte[]{2}))
                .param("replaceExisting", "true").header("Authorization", token))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.versionCount").value(2));
        mvc.perform(multipart("/api/datasets/{id}/files", ids[0])
                .file(new MockMultipartFile("file", "b.csv", "application/octet-stream", new byte[]{3}))
                .header("Authorization", token)).andExpect(status().isCreated());
        mvc.perform(put(draftsPath + "/{id}", ids[0]).header("Authorization", token)
                .contentType("application/json").content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imageCount").value(1)).andExpect(jsonPath("$.fileCount").value(2))
                .andExpect(jsonPath("$.creatorUserId").value("login-creator")).andExpect(jsonPath("$.creatorUsername").value("이름-creator"));
        mvc.perform(get("/api/datasets/{id}/files", ids[1]).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].versionCount").value(1));
        mvc.perform(get("/api/datasets/{id}/images", ids[1]).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].description").value("base image"));
        mvc.perform(get("/api/datasets/d/files/{id}/content", parent).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(content().bytes(new byte[]{1}));
        mvc.perform(get("/api/datasets/version-targets").header("Authorization", token))
                .andExpect(jsonPath("$.length()").value(2));
        mvc.perform(delete("/api/datasets/d/versions/{id}", base).header("Authorization", bearer("member")))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/datasets/d/versions/{id}", base).header("Authorization", token))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/datasets/d/versions/{id}", base).header("Authorization", token))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/datasets/d/versions").header("Authorization", token))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get(draftsPath).header("Authorization", token))
                .andExpect(jsonPath("$.length()").value(2)).andExpect(jsonPath("$[0].baseVersionNumber").value(1));
        mvc.perform(post(draftsPath + "/{id}/publish", ids[0]).header("Authorization", token)
                .contentType("application/json").content("{}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.versionNumber").value(2));
        mvc.perform(get(draftsPath).header("Authorization", token))
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].draftId").value(ids[1]))
                .andExpect(jsonPath("$[0].imageCount").value(1)).andExpect(jsonPath("$[0].fileCount").value(1));
        mvc.perform(get("/api/datasets/{id}/files", ids[0]).header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(delete(draftsPath + "/{id}", ids[1]).header("Authorization", token)).andExpect(status().isNoContent());
        mvc.perform(get(draftsPath).header("Authorization", token)).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/datasets/d/versions").header("Authorization", token))
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].versionNumber").value(2));
    }
    @Test void savesAndResumesDraftWithoutCreatingPermanentVersion() throws Exception {
        var token = bearer("creator");
        var baseVersionId = version("d").get("versionId").asText();
        var draftPath = "/api/datasets/d/versions/draft";
        mvc.perform(get(draftPath).header("Authorization", token)).andExpect(status().isNoContent());
        mvc.perform(post("/api/datasets/d/versions/{id}/restore", baseVersionId).header("Authorization", token))
                .andExpect(status().isOk());
        var fileId = upload("files", "draft.csv", new byte[]{1}, false, "").get("fileId").asText();
        mvc.perform(put(draftPath).header("Authorization", token)
                .contentType("application/json").content("{\"changeNote\":\"중간 저장\"}")).andExpect(status().isOk());
        mvc.perform(get(draftPath).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.baseVersionId").value(baseVersionId)).andExpect(jsonPath("$.changeNote").value("중간 저장"));
        mvc.perform(get("/api/datasets/d/files").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].fileId").value(fileId));
        mvc.perform(get("/api/datasets/d/versions").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        assertThat(version("d").get("fileCount").asInt()).isEqualTo(1);
        mvc.perform(get(draftPath).header("Authorization", token)).andExpect(status().isNoContent());
    }
    @Test void preservesFullSnapshotsAndDownloadsReplacedOrDeletedFileVersions()throws Exception{
        String image=upload("images","a.png",png,false,"이전 이미지 설명").get("imageId").asText();
        byte[] oldBytes="old data".getBytes();String file=upload("files","data.csv",oldBytes,false,"이전 파일 설명").get("fileId").asText();
        long before;try(var paths=Files.walk(ROOT)){before=paths.filter(Files::isRegularFile).count();}
        JsonNode v1=version("d");String first=v1.get("versionId").asText();assertThat(v1.get("imageCount").asInt()).isEqualTo(1);assertThat(v1.get("fileCount").asInt()).isEqualTo(1);
        try(var paths=Files.walk(ROOT)){assertThat(paths.filter(Files::isRegularFile).count()).isEqualTo(before);}
        mvc.perform(patch("/api/datasets/d/images/descriptions").header("Authorization",bearer("creator")).contentType("application/json").content("{\"items\":[{\"imageId\":\""+image+"\",\"description\":\"바뀐 설명\"}]}" )).andExpect(status().isOk());
        mvc.perform(delete("/api/datasets/d/images/{id}",image).header("Authorization",bearer("creator"))).andExpect(status().isNoContent());
        upload("files","data.csv","new data".getBytes(),true,"새 파일 설명");
        jdbc.update("UPDATE dataset SET name='새 이름',description='새 설명' WHERE dataset_id='d'");
        JsonNode v2=version("d");assertThat(v2.get("versionNumber").asInt()).isEqualTo(2);assertThat(v2.get("imageCount").asInt()).isZero();assertThat(v2.get("fileCount").asInt()).isEqualTo(1);
        mvc.perform(get("/api/datasets/d/versions/{id}",first).header("Authorization",bearer("creator"))).andExpect(jsonPath("$.name").value("원본 이름")).andExpect(jsonPath("$.description").value("원본 설명"));
        mvc.perform(get("/api/datasets/d/versions/{id}/entries",first).header("Authorization",bearer("creator")))
                .andExpect(jsonPath("$.length()").value(2)).andExpect(jsonPath("$[?(@.kind=='images')].description").value(org.hamcrest.Matchers.contains("이전 이미지 설명")))
                .andExpect(jsonPath("$[?(@.kind=='files')].versionCount").value(org.hamcrest.Matchers.contains(1)));
        mvc.perform(get("/api/datasets/d/images/{id}/content",image).header("Authorization",bearer("creator"))).andExpect(status().isNotFound());
        mvc.perform(get("/api/datasets/d/versions/{version}/images/{entry}/content",first,image).header("Authorization",bearer("creator"))).andExpect(content().bytes(png));
        mvc.perform(get("/api/datasets/d/versions/{version}/images/{entry}/thumbnail",first,image).header("Authorization",bearer("creator")))
                .andExpect(status().isOk()).andExpect(content().contentType("image/png"));
        mvc.perform(get("/api/datasets/d/versions/{version}/files/{entry}/content",first,file).header("Authorization",bearer("creator"))).andExpect(content().bytes(oldBytes)).andExpect(content().contentType("application/octet-stream"));
        String second=v2.get("versionId").asText();
        mvc.perform(get("/api/datasets/d/versions/{version}/images/{entry}/thumbnail",second,image).header("Authorization",bearer("creator")))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/datasets/d/versions/{version}/files/{entry}/content",second,file).header("Authorization",bearer("creator"))).andExpect(status().isNotFound());
    }
    @Test void protectsVersionedDatasetsAndSourceRowsAndDoesNotExposeVersionMutation()throws Exception{
        String image=upload("images","a.png",png,false,"").get("imageId").asText();String version=version("d").get("versionId").asText();
        int history=jdbc.queryForObject("SELECT COUNT(*) FROM dataset_image_history",Integer.class);
        mvc.perform(delete("/api/datasets/d").header("Authorization",bearer("creator"))).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dataset_image_history",Integer.class)).isEqualTo(history);
        assertThatThrownBy(()->jdbc.update("DELETE FROM dataset_image WHERE image_id=?",image)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(()->jdbc.update("DELETE FROM dataset WHERE dataset_id='d'")).isInstanceOf(DataIntegrityViolationException.class);
        mvc.perform(delete("/api/datasets/d/versions/{id}",version).header("Authorization",bearer("creator"))).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dataset_version_image WHERE version_id=?", Integer.class, version)).isEqualTo(1);
        mvc.perform(delete("/api/datasets/empty").header("Authorization",bearer("creator"))).andExpect(status().isNoContent());
    }
    @Test void requiresVersionPermissionsManagementScopeAndActiveMembership()throws Exception{
        String version=version("d").get("versionId").asText();
        mvc.perform(get("/api/datasets/d/versions")).andExpect(status().isUnauthorized());
        for(String user:new String[]{"outsider","no-permission"}){
            mvc.perform(get("/api/datasets/d/versions").header("Authorization",bearer(user))).andExpect(status().isForbidden());
            mvc.perform(post("/api/datasets/d/versions").header("Authorization",bearer(user)).contentType("application/json").content("{}" )).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/datasets/d/versions").header("Authorization",bearer("member"))).andExpect(status().isOk());
        mvc.perform(post("/api/datasets/d/versions").header("Authorization",bearer("member")).contentType("application/json").content("{}" )).andExpect(status().isForbidden());
        mvc.perform(get("/api/datasets/version-targets").header("Authorization",bearer("creator"))).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get("/api/datasets/empty/versions/{id}",version).header("Authorization",bearer("creator"))).andExpect(status().isNotFound());
        jdbc.update("UPDATE workspace_member SET status='LEFT' WHERE user_key='creator'");
        mvc.perform(get("/api/datasets/d/versions").header("Authorization",bearer("creator"))).andExpect(status().isForbidden());
        jdbc.update("UPDATE workspace_member SET status='ACTIVE' WHERE user_key='creator'");jdbc.update("UPDATE workspace SET status='ARCHIVED' WHERE workspace_id='a'");
        mvc.perform(get("/api/datasets/d/versions").header("Authorization",bearer("creator"))).andExpect(status().isForbidden());
    }
    <T>T asCreator(Callable<T> task)throws Exception{
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("creator","",List.of()));
        try{return task.call();}finally{SecurityContextHolder.clearContext();}
    }
    @Test void createsEmptySnapshotsAndRollsBackAllSnapshotRows()throws Exception{
        JsonNode empty=version("empty");assertThat(empty.get("imageCount").asInt()).isZero();assertThat(empty.get("fileCount").asInt()).isZero();
        upload("images","a.png",png,false,"");upload("files","a.csv",new byte[]{1},false,"");
        asCreator(()->{
            assertThatThrownBy(()->new TransactionTemplate(transactions).executeWithoutResult(status->{service.create("d","rollback");throw new IllegalStateException("rollback");})).isInstanceOf(IllegalStateException.class);return null;
        });
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dataset_version WHERE dataset_id='d'",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dataset_version_image",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dataset_version_file",Integer.class)).isZero();
        mvc.perform(post("/api/datasets/d/versions").header("Authorization",bearer("creator")).contentType("application/json").content(json.writeValueAsString(java.util.Map.of("changeNote","x".repeat(2001))))).andExpect(status().isBadRequest());
    }
    @Test void serializesConcurrentVersionNumbers()throws Exception{
        upload("files","a.csv",new byte[]{1},false,"");
        try(var executor=Executors.newFixedThreadPool(2)){
            var start=new CountDownLatch(1);
            Callable<Integer> task=()->asCreator(()->{start.await(5,TimeUnit.SECONDS);return service.create("d","concurrent").versionNumber();});
            var first=executor.submit(task);var second=executor.submit(task);start.countDown();
            assertThat(List.of(first.get(10,TimeUnit.SECONDS),second.get(10,TimeUnit.SECONDS))).containsExactlyInAnyOrder(1,2);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dataset_version_file",Integer.class)).isEqualTo(2);
        }
    }

    @Test void editsFromV5AndCreatesV10WithoutChangingPastSnapshotsOrCopyingBytes()throws Exception{
        String image=upload("images","a.png",png,false,"v5 이미지 설명").get("imageId").asText();
        String file=upload("files","a.csv","v5 data".getBytes(),false,"v5 파일 설명").get("fileId").asText();
        JsonNode base=null;for(int i=1;i<=5;i++)base=version("d");String v5=base.get("versionId").asText();
        upload("images","a.png",png,true,"현재 이미지");String newer=upload("files","a.csv","v9 data".getBytes(),true,"현재 파일").get("fileId").asText();
        upload("files","extra.csv",new byte[]{9},false,"기준 밖 파일");
        jdbc.update("UPDATE dataset SET name='현재 이름',description='현재 설명' WHERE dataset_id='d'");
        JsonNode last=null;for(int i=6;i<=9;i++)last=version("d");String v9=last.get("versionId").asText();
        long before;try(var paths=Files.walk(ROOT)){before=paths.filter(Files::isRegularFile).count();}
        mvc.perform(post("/api/datasets/d/versions/{id}/restore",v5).header("Authorization",bearer("creator"))).andExpect(status().isOk()).andExpect(jsonPath("$.versionNumber").value(5));
        try(var paths=Files.walk(ROOT)){assertThat(paths.filter(Files::isRegularFile).count()).isEqualTo(before);}
        assertThat(jdbc.queryForObject("SELECT MAX(version_number) FROM dataset_version WHERE dataset_id='d'",Integer.class)).isEqualTo(9);
        assertThat(jdbc.queryForObject("SELECT name FROM dataset WHERE dataset_id='d'",String.class)).isEqualTo("원본 이름");
        mvc.perform(get("/api/datasets/d/images").header("Authorization",bearer("creator"))).andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].imageId").value(image)).andExpect(jsonPath("$[0].description").value("v5 이미지 설명"));
        mvc.perform(get("/api/datasets/d/files").header("Authorization",bearer("creator"))).andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].fileId").value(file));
        mvc.perform(get("/api/datasets/d/files/{id}/content",file).header("Authorization",bearer("creator"))).andExpect(content().bytes("v5 data".getBytes()));
        upload("images","a.png",png,true,"v10 이미지");
        mvc.perform(patch("/api/datasets/d/files/descriptions").header("Authorization",bearer("creator")).contentType("application/json")
                .content("{\"items\":[{\"fileId\":\""+file+"\",\"description\":\"v10 파일 설명\"}]}" )).andExpect(status().isOk());
        JsonNode v10=version("d");assertThat(v10.get("versionNumber").asInt()).isEqualTo(10);assertThat(v10.get("fileCount").asInt()).isEqualTo(1);
        mvc.perform(get("/api/datasets/d/versions/{id}/entries",v5).header("Authorization",bearer("creator"))).andExpect(jsonPath("$[?(@.kind=='files')].description").value(org.hamcrest.Matchers.contains("v5 파일 설명")));
        mvc.perform(get("/api/datasets/d/versions/{version}/files/{entry}/content",v9,newer).header("Authorization",bearer("creator"))).andExpect(content().bytes("v9 data".getBytes()));
        mvc.perform(get("/api/datasets/d/versions/{id}/entries",v10.get("versionId").asText()).header("Authorization",bearer("creator"))).andExpect(jsonPath("$[?(@.kind=='files')].description").value(org.hamcrest.Matchers.contains("v10 파일 설명")));
    }
    @Test void restorationOfEmptySnapshotClearsOnlyTheWorkingCopy()throws Exception{
        String base=version("d").get("versionId").asText();
        String image=upload("images","a.png",png,false,"").get("imageId").asText();upload("files","a.csv",new byte[]{1},false,"");
        String latest=version("d").get("versionId").asText();
        mvc.perform(post("/api/datasets/d/versions/{id}/restore",base).header("Authorization",bearer("creator"))).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dataset_image WHERE is_deleted=FALSE",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dataset_file WHERE is_deleted=FALSE",Integer.class)).isZero();
        mvc.perform(get("/api/datasets/d/versions/{id}/entries",latest).header("Authorization",bearer("creator"))).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get("/api/datasets/d/versions/{version}/images/{entry}/content",latest,image).header("Authorization",bearer("creator"))).andExpect(content().bytes(png));
    }
    @Test void restorationRequiresExplicitPermissionReadAndManagementScope()throws Exception{
        String version=version("d").get("versionId").asText();
        mvc.perform(post("/api/datasets/d/versions/{id}/restore",version)).andExpect(status().isUnauthorized());
        for(String user:new String[]{"outsider","member","no-permission"})mvc.perform(post("/api/datasets/d/versions/{id}/restore",version).header("Authorization",bearer(user))).andExpect(status().isForbidden());
        mvc.perform(post("/api/datasets/empty/versions/{id}/restore",version).header("Authorization",bearer("creator"))).andExpect(status().isNotFound());
        jdbc.update("DELETE FROM auth_role_permission WHERE permission_code='dataset:version:restore'");
        mvc.perform(post("/api/datasets/d/versions/{id}/restore",version).header("Authorization",bearer("creator"))).andExpect(status().isForbidden());
        jdbc.update("INSERT INTO auth_role_permission(role_code,permission_code) VALUES('manager','dataset:version:restore')");
        jdbc.update("DELETE FROM auth_role_permission WHERE permission_code='dataset:version:read'");
        mvc.perform(post("/api/datasets/d/versions/{id}/restore",version).header("Authorization",bearer("creator"))).andExpect(status().isForbidden());
    }
    @Test void failedRestorationKeepsMetadataFilesAndHistoryUnchanged()throws Exception{
        String old=upload("files","a.csv",new byte[]{1},false,"기준 설명").get("fileId").asText();String base=version("d").get("versionId").asText();
        String current=upload("files","a.csv",new byte[]{2},true,"현재 설명").get("fileId").asText();
        jdbc.update("UPDATE dataset SET name='현재 이름' WHERE dataset_id='d'");
        int history=jdbc.queryForObject("SELECT COUNT(*) FROM dataset_file_history",Integer.class);
        asCreator(()->{
            assertThatThrownBy(()->new TransactionTemplate(transactions).executeWithoutResult(status->{service.restore("d",base);throw new IllegalStateException("rollback");})).isInstanceOf(IllegalStateException.class);return null;
        });
        assertThat(jdbc.queryForObject("SELECT file_id FROM dataset_file WHERE dataset_id='d' AND is_deleted=FALSE",String.class)).isEqualTo(current);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dataset_file_history",Integer.class)).isEqualTo(history);
        Path oldPath=ROOT.resolve(jdbc.queryForObject("SELECT storage_path FROM dataset_file WHERE file_id=?",String.class,old));Files.delete(oldPath);
        mvc.perform(post("/api/datasets/d/versions/{id}/restore",base).header("Authorization",bearer("creator"))).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT name FROM dataset WHERE dataset_id='d'",String.class)).isEqualTo("현재 이름");
        assertThat(jdbc.queryForObject("SELECT file_id FROM dataset_file WHERE is_deleted=FALSE",String.class)).isEqualTo(current);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dataset_file_history",Integer.class)).isEqualTo(history);
    }
}
