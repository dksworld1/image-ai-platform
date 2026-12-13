package com.imageaiplatform.dataset.dao.impl;

import com.imageaiplatform.dataset.dao.DatasetLabelDao;
import com.imageaiplatform.dataset.domain.DatasetLabelSet;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot.Assignment;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot.Image;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot.Version;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class JdbcDatasetLabelDao implements DatasetLabelDao {
    private static final RowMapper<Version> VERSION = (row, index) -> new Version(
            row.getString("label_version_id"), row.getInt("version_number"), row.getString("name"),
            row.getObject("created_at", OffsetDateTime.class));

    private final JdbcTemplate jdbc;
    private final JsonMapper json = JsonMapper.builder().build();

    public JdbcDatasetLabelDao(@Qualifier("appDataSource") DataSource dataSource) {
        jdbc = new JdbcTemplate(dataSource);
    }

    @Override
    public List<DatasetLabelSet> listSets(String datasetId) {
        return jdbc.query("""
                SELECT label_set_id, name, labels_json
                FROM dataset_label_set WHERE dataset_id = ? ORDER BY name
                """, (row, index) -> new DatasetLabelSet(row.getString("label_set_id"), row.getString("name"),
                json.readValue(row.getString("labels_json"), new TypeReference<List<String>>() {})), datasetId);
    }

    @Override
    public void insertSet(String datasetId, DatasetLabelSet set, OffsetDateTime now, String actor) {
        jdbc.update("""
                INSERT INTO dataset_label_set (label_set_id, dataset_id, name, labels_json,
                    created_at, updated_at, created_by, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, set.labelSetId(), datasetId, set.name(), json.writeValueAsString(set.labels()), now, now, actor, actor);
    }

    @Override
    public boolean updateSet(String datasetId, DatasetLabelSet set, OffsetDateTime now, String actor) {
        return jdbc.update("""
                UPDATE dataset_label_set SET name = ?, labels_json = ?, updated_at = ?, updated_by = ?
                WHERE dataset_id = ? AND label_set_id = ?
                """, set.name(), json.writeValueAsString(set.labels()), now, actor, datasetId, set.labelSetId()) == 1;
    }

    @Override
    public List<Version> list(String versionId) {
        return jdbc.query("""
                SELECT label_version_id, version_number, name, created_at
                FROM dataset_label_version WHERE version_id = ? ORDER BY version_number DESC
                """, VERSION, versionId);
    }

    @Override
    public DatasetLabelSnapshot find(String versionId, String labelVersionId) {
        var version = jdbc.query("""
                SELECT label_version_id, version_number, name, created_at
                FROM dataset_label_version WHERE version_id = ? AND label_version_id = ?
                """, VERSION, versionId, labelVersionId).stream().findFirst().orElse(null);
        if (version == null) return null;

        var labels = jdbc.queryForList("""
                SELECT name FROM dataset_label_definition WHERE label_version_id = ? ORDER BY name
                """, String.class, labelVersionId);
        var images = new LinkedHashMap<String, Image>();
        jdbc.query("""
                SELECT image_id, attributes_json FROM dataset_label_image
                WHERE label_version_id = ? ORDER BY image_id
                """, row -> {
            var imageId = row.getString("image_id");
            images.put(imageId, new Image(imageId, row.getString("attributes_json"), new ArrayList<>()));
        }, labelVersionId);
        jdbc.query("""
                SELECT image_id, label_name, attributes_json FROM dataset_image_label
                WHERE label_version_id = ? ORDER BY label_name
                """, row -> {
            images.get(row.getString("image_id")).labels().add(
                    new Assignment(row.getString("label_name"), row.getString("attributes_json")));
        }, labelVersionId);
        return new DatasetLabelSnapshot(version, labels, List.copyOf(images.values()));
    }

    @Override
    public Integer nextNumber(String versionId) {
        return jdbc.queryForObject("""
                SELECT COALESCE(MAX(version_number), 0) + 1 FROM dataset_label_version WHERE version_id = ?
                """, Integer.class, versionId);
    }

    @Override
    public void insert(String versionId, DatasetLabelSnapshot snapshot, String actor) {
        var version = snapshot.version();
        var id = version.labelVersionId();
        var now = version.createdAt();
        jdbc.update("""
                INSERT INTO dataset_label_version (label_version_id, version_id, version_number, name,
                    created_at, updated_at, created_by, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, id, versionId, version.versionNumber(), version.name(), now, now, actor, actor);
        insertDefinitions(id, snapshot.labels(), now, actor);
        jdbc.batchUpdate("""
                INSERT INTO dataset_label_image (label_version_id, version_id, image_id, attributes_json,
                    created_at, updated_at, created_by, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, snapshot.images().stream().map(image -> new Object[]{
                        id, versionId, image.imageId(), image.attributesJson(), now, now, actor, actor}).toList());
        insertAssignments(snapshot.images().stream().flatMap(image -> image.labels().stream().map(label -> new Object[]{
                id, image.imageId(), label.name(), label.attributesJson(), now, now, actor, actor})).toList());
    }

    @Override
    public void overwrite(String versionId, DatasetLabelSnapshot before, DatasetLabelSnapshot after, OffsetDateTime now, String actor) {
        var id = after.version().labelVersionId();
        jdbc.update("""
                UPDATE dataset_label_version SET updated_at = ?, updated_by = ?
                WHERE version_id = ? AND label_version_id = ?
                """, now, actor, versionId, id);
        var previousNames = new HashSet<>(before.labels());
        var nextNames = new HashSet<>(after.labels());
        insertDefinitions(id, after.labels().stream().filter(name -> !previousNames.contains(name)).toList(), now, actor);
        var previousImages = new HashMap<String, Image>();
        before.images().forEach(image -> previousImages.put(image.imageId(), image));
        var removed = new ArrayList<Object[]>();
        var added = new ArrayList<Object[]>();
        var changed = new ArrayList<Object[]>();
        var changedImages = new ArrayList<Object[]>();
        for (var image : after.images()) {
            var oldImage = previousImages.get(image.imageId());
            if (!Objects.equals(oldImage.attributesJson(), image.attributesJson())) {
                changedImages.add(new Object[]{image.attributesJson(), now, actor, id, image.imageId()});
            }
            var oldLabels = new HashMap<String, Assignment>();
            oldImage.labels().forEach(label -> oldLabels.put(label.name(), label));
            for (var label : image.labels()) {
                var oldLabel = oldLabels.remove(label.name());
                if (oldLabel == null) {
                    added.add(new Object[]{id, image.imageId(), label.name(), label.attributesJson(), now, now, actor, actor});
                } else if (!Objects.equals(oldLabel.attributesJson(), label.attributesJson())) {
                    changed.add(new Object[]{label.attributesJson(), now, actor, id, image.imageId(), label.name()});
                }
            }
            oldLabels.keySet().forEach(name -> removed.add(new Object[]{id, image.imageId(), name}));
        }
        jdbc.batchUpdate("""
                UPDATE dataset_label_image SET attributes_json = ?, updated_at = ?, updated_by = ?
                WHERE label_version_id = ? AND image_id = ?
                """, changedImages);
        jdbc.batchUpdate("""
                DELETE FROM dataset_image_label WHERE label_version_id = ? AND image_id = ? AND label_name = ?
                """, removed);
        jdbc.batchUpdate("""
                UPDATE dataset_image_label SET attributes_json = ?, updated_at = ?, updated_by = ?
                WHERE label_version_id = ? AND image_id = ? AND label_name = ?
                """, changed);
        insertAssignments(added);
        jdbc.batchUpdate("""
                DELETE FROM dataset_label_definition WHERE label_version_id = ? AND name = ?
                """, before.labels().stream().filter(name -> !nextNames.contains(name)).map(name -> new Object[]{id, name}).toList());
    }

    private void insertDefinitions(String id, List<String> names, OffsetDateTime now, String actor) {
        jdbc.batchUpdate("""
                INSERT INTO dataset_label_definition (label_version_id, name,
                    created_at, updated_at, created_by, updated_by) VALUES (?, ?, ?, ?, ?, ?)
                """, names.stream().map(name -> new Object[]{id, name, now, now, actor, actor}).toList());
    }

    private void insertAssignments(List<Object[]> rows) {
        jdbc.batchUpdate("""
                INSERT INTO dataset_image_label (label_version_id, image_id, label_name, attributes_json,
                    created_at, updated_at, created_by, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, rows);
    }
}
