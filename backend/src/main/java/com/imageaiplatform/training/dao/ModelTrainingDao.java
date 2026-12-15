package com.imageaiplatform.training.dao;
import com.imageaiplatform.training.domain.ModelTraining.*;
import java.util.List;
import java.util.Map;
public interface ModelTrainingDao {
    List<com.imageaiplatform.training.domain.ModelCatalog.Choice> models(String workspaceId);
    void insert(Run run);
    void update(Map<String,Object> values);
    Run run(String runId);
    Item item(String runId);
    List<Item> list(String workspaceId);
}
