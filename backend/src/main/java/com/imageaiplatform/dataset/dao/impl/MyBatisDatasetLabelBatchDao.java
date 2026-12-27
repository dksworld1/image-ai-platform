package com.imageaiplatform.dataset.dao.impl;

import com.imageaiplatform.dataset.dao.DatasetLabelBatchDao;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot.Assignment;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot.Image;
import com.imageaiplatform.dataset.domain.LabelSettings;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Objects;
import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Repository
@Transactional(value="appTransactionManager", propagation=Propagation.MANDATORY)
public class MyBatisDatasetLabelBatchDao implements DatasetLabelBatchDao {
    private final SqlSession batch;
    private final JsonMapper json = JsonMapper.builder().build();

    public MyBatisDatasetLabelBatchDao(@Qualifier("appBatchSqlSessionTemplate") SqlSession batch) {
        this.batch = batch;
    }

    private record Stamp(String id, OffsetDateTime now, String actor) {}
    private record Definition(String id, String name, String settings, OffsetDateTime now, String actor) {}
    private record ImageRow(String id, String imageId, String attributes, OffsetDateTime now, String actor) {}
    private record Mapping(String id, String imageId, String name, String attributes, OffsetDateTime now, String actor) {}

    private String settingsJson(LabelSettings settings) {
        return settings == null ? null : json.writeValueAsString(settings);
    }

    private Definition definition(Stamp stamp, String name, LabelSettings settings) {
        return new Definition(stamp.id(), name, settingsJson(settings),
                stamp.now(), stamp.actor());
    }

    // 행마다 세션 프록시와 매개변수 매핑을 반복하지 않도록 INSERT만 고정 크기 배열로 묶는다.
    private record Rows(Stamp stamp, String versionId, String[] keys, String[] names, String[] values) {}

    private final class Writes {
        private final Stamp stamp;
        private final String versionId;
        private final ArrayList<String> keys = new ArrayList<>();
        private final ArrayList<String> names = new ArrayList<>();
        private final ArrayList<String> values = new ArrayList<>();
        private String insert;
        private int pending;

        Writes(Stamp stamp, String versionId) {
            this.stamp = stamp;
            this.versionId = versionId;
        }

        void insert(String statement, String key, String name, String value) {
            if (!statement.equals(insert)) sendRows();
            insert = statement;
            keys.add(key);
            names.add(name);
            values.add(value);
            if (keys.size() == 250 || pending + keys.size() == 1000) sendRows();
        }

        private void sendRows() {
            if (keys.isEmpty()) return;
            batch.insert(insert, new Rows(stamp, versionId, keys.toArray(String[]::new),
                    names.toArray(String[]::new), values.toArray(String[]::new)));
            pending += keys.size();
            keys.clear();
            names.clear();
            values.clear();
            if (pending >= 1000) flushBatch();
        }

        void add(String statement, Object row) {
            sendRows();
            batch.update(statement, row);
            if (++pending >= 1000) flushBatch();
        }

        void flush() {
            sendRows();
            flushBatch();
        }

        private void flushBatch() {
            if (pending > 0) batch.flushStatements();
            pending = 0;
        }
    }

    @Override
    public void insert(String versionId, DatasetLabelSnapshot snapshot, String actor) {
        var stamp = new Stamp(snapshot.version().labelVersionId(), snapshot.version().createdAt(), actor);
        var writes = new Writes(stamp, versionId);
        for (var name : snapshot.labels())
            writes.insert("labelBatch.insertDefinition", name, null, settingsJson(snapshot.settings().get(name)));
        for (var image : snapshot.images())
            writes.insert("labelBatch.insertImage", image.imageId(), null, image.attributesJson());
        for (var image : snapshot.images()) {
            for (var label : image.labels())
                writes.insert("labelBatch.insertMapping", image.imageId(), label.name(), label.attributesJson());
        }
        writes.flush();
    }

    @Override
    public void overwrite(DatasetLabelSnapshot before, DatasetLabelSnapshot after, OffsetDateTime now, String actor) {
        var stamp = new Stamp(after.version().labelVersionId(), now, actor);
        var writes = new Writes(stamp, null);
        var previousNames = new HashSet<>(before.labels());
        var nextNames = new HashSet<>(after.labels());
        for (var name : after.labels()) {
            if (!previousNames.contains(name))
                writes.insert("labelBatch.insertDefinition", name, null, settingsJson(after.settings().get(name)));
        }
        for (var name : after.labels()) {
            if (previousNames.contains(name) && !Objects.equals(before.settings().get(name), after.settings().get(name)))
                writes.add("labelBatch.updateDefinition", definition(stamp, name, after.settings().get(name)));
        }
        var previousImages = new HashMap<String, Image>();
        before.images().forEach(image -> previousImages.put(image.imageId(), image));
        var removed = new ArrayList<Mapping>();
        var added = new ArrayList<Mapping>();
        var changed = new ArrayList<Mapping>();
        for (var image : after.images()) {
            var oldImage = previousImages.get(image.imageId());
            if (!Objects.equals(oldImage.attributesJson(), image.attributesJson()))
                writes.add("labelBatch.updateImage", new ImageRow(stamp.id(), image.imageId(), image.attributesJson(), now, actor));
            var oldLabels = new HashMap<String, Assignment>();
            oldImage.labels().forEach(label -> oldLabels.put(label.name(), label));
            for (var label : image.labels()) {
                var old = oldLabels.remove(label.name());
                if (old != null && Objects.equals(old.attributesJson(), label.attributesJson())) continue;
                var row = new Mapping(stamp.id(), image.imageId(), label.name(), label.attributesJson(), now, actor);
                if (old == null) added.add(row);
                else changed.add(row);
            }
            oldLabels.keySet().forEach(name -> removed.add(new Mapping(stamp.id(), image.imageId(), name, null, now, actor)));
        }
        removed.forEach(row -> writes.add("labelBatch.deleteMapping", row));
        changed.forEach(row -> writes.add("labelBatch.updateMapping", row));
        added.forEach(row -> writes.insert("labelBatch.insertMapping", row.imageId(), row.name(), row.attributes()));
        for (var name : before.labels()) {
            if (!nextNames.contains(name)) writes.add("labelBatch.deleteDefinition", definition(stamp, name, null));
        }
        writes.flush();
    }
}
