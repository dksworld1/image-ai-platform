package com.imageaiplatform.dataset.dao;

import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot;
import com.imageaiplatform.dataset.domain.DatasetLabelSet;
import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot.Version;
import java.util.List;
import java.time.OffsetDateTime;

public interface DatasetLabelDao {
    List<DatasetLabelSet> listSets(String datasetId);
    boolean hasSet(String datasetId, String labelSetId);
    void insertSet(String datasetId, DatasetLabelSet set, OffsetDateTime now, String actor);
    boolean updateSet(String datasetId, DatasetLabelSet set, OffsetDateTime now, String actor);
    List<Version> list(String versionId);
    DatasetLabelSnapshot find(String versionId, String labelVersionId);
    Integer nextNumber(String versionId);
    void insert(String versionId, DatasetLabelSnapshot snapshot, String actor);
    void overwrite(String versionId, DatasetLabelSnapshot before, DatasetLabelSnapshot after, OffsetDateTime now, String actor);
    boolean markDeleted(String versionId, String labelVersionId, OffsetDateTime now, String actor);
}
