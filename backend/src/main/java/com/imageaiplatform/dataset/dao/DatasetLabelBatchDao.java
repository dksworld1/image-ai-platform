package com.imageaiplatform.dataset.dao;

import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot;
import java.time.OffsetDateTime;

public interface DatasetLabelBatchDao {
    void insert(String versionId, DatasetLabelSnapshot snapshot, String actor);
    void overwrite(DatasetLabelSnapshot before, DatasetLabelSnapshot after, OffsetDateTime now, String actor);
}
