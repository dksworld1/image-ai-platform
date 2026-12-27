package com.imageaiplatform.dataset.dao.impl;

import com.imageaiplatform.dataset.dao.DatasetLabelBatchDao;
import com.imageaiplatform.dataset.dao.DatasetLabelDao;
import com.imageaiplatform.dataset.domain.DatasetLabelSet;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot.Assignment;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot.Image;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot.Version;
import com.imageaiplatform.dataset.domain.LabelSettings;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class MyBatisDatasetLabelDao implements DatasetLabelDao {
    private final SqlSession session;
    private final DatasetLabelBatchDao batch;
    private final JsonMapper json = JsonMapper.builder().build();

    public MyBatisDatasetLabelDao(@Qualifier("appSqlSessionTemplate") SqlSession session, DatasetLabelBatchDao batch) {
        this.session = session;
        this.batch = batch;
    }

    private record LabelSetRow(String id, String name, String labels, String settings) {}
    private record Header(String id, Integer number, String name, OffsetDateTime createdAt, String setId) {}
    private record Definition(String name, String settings) {}
    private record ImageRow(String imageId, String attributes) {}
    private record Mapping(String imageId, String name, String attributes) {}

    @Override
    public List<DatasetLabelSet> listSets(String datasetId) {
        return session.<LabelSetRow>selectList("datasetLabel.listSets", datasetId).stream()
                .map(row -> new DatasetLabelSet(row.id(), row.name(),
                        json.readValue(row.labels(), new TypeReference<List<String>>() {}),
                        row.settings() == null ? Map.of() : json.readValue(row.settings(),
                                new TypeReference<Map<String, LabelSettings>>() {}))).toList();
    }

    @Override
    public boolean hasSet(String datasetId, String labelSetId) {
        return Boolean.TRUE.equals(session.selectOne("datasetLabel.hasSet", Map.of("dataset", datasetId, "id", labelSetId)));
    }

    private Map<String,Object> setValues(String datasetId, DatasetLabelSet set, OffsetDateTime now, String actor) {
        return Map.of("dataset", datasetId, "id", set.labelSetId(), "name", set.name(),
                "labels", json.writeValueAsString(set.labels()), "settings", json.writeValueAsString(set.settings()),
                "now", now, "actor", actor);
    }

    @Override
    public void insertSet(String datasetId, DatasetLabelSet set, OffsetDateTime now, String actor) {
        session.insert("datasetLabel.insertSet", setValues(datasetId, set, now, actor));
    }

    @Override
    public boolean updateSet(String datasetId, DatasetLabelSet set, OffsetDateTime now, String actor) {
        return session.update("datasetLabel.updateSet", setValues(datasetId, set, now, actor)) == 1;
    }

    @Override
    public List<Version> list(String versionId) {
        return session.selectList("datasetLabel.list", versionId);
    }

    @Override
    public DatasetLabelSnapshot find(String versionId, String labelVersionId) {
        Header header = session.selectOne("datasetLabel.header", Map.of("version", versionId, "id", labelVersionId));
        if (header == null) return null;
        var version = new Version(header.id(), header.number(), header.name(), header.createdAt());
        var settings = new HashMap<String, LabelSettings>();
        var names = new ArrayList<String>();
        for (var row : session.<Definition>selectList("datasetLabel.definitions", labelVersionId)) {
            names.add(row.name());
            if (row.settings() != null) settings.put(row.name(), json.readValue(row.settings(), LabelSettings.class));
        }
        var images = new LinkedHashMap<String, Image>();
        session.<ImageRow>select("datasetLabel.images", labelVersionId, context -> {
            ImageRow row = (ImageRow) context.getResultObject();
            images.put(row.imageId(), new Image(row.imageId(), row.attributes(), new ArrayList<>()));
        });
        session.<Mapping>select("datasetLabel.mappings", labelVersionId, context -> {
            Mapping row = (Mapping) context.getResultObject();
            images.get(row.imageId()).labels().add(new Assignment(row.name(), row.attributes()));
        });
        return new DatasetLabelSnapshot(version, names, List.copyOf(images.values()), settings, header.setId());
    }

    @Override
    public Integer nextNumber(String versionId) {
        return session.selectOne("datasetLabel.nextNumber", versionId);
    }

    private record Change(String version, String id, String setId, OffsetDateTime now, String actor) {}

    @Override
    @Transactional("appTransactionManager")
    public void insert(String versionId, DatasetLabelSnapshot snapshot, String actor) {
        session.insert("datasetLabel.insert", Map.of("version", versionId, "snapshot", snapshot, "actor", actor));
        batch.insert(versionId, snapshot, actor);
    }

    @Override
    @Transactional("appTransactionManager")
    public void overwrite(String versionId, DatasetLabelSnapshot before, DatasetLabelSnapshot after, OffsetDateTime now, String actor) {
        session.update("datasetLabel.overwrite", new Change(versionId, after.version().labelVersionId(), after.labelSetId(), now, actor));
        batch.overwrite(before, after, now, actor);
    }

    @Override
    public boolean markDeleted(String versionId, String labelVersionId, OffsetDateTime now, String actor) {
        return session.update("datasetLabel.markDeleted", new Change(versionId, labelVersionId, null, now, actor)) == 1;
    }
}
