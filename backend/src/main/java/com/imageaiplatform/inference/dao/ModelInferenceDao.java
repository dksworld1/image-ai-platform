package com.imageaiplatform.inference.dao;
import com.imageaiplatform.inference.domain.ModelInference.*;
import java.util.List;
import java.util.Map;
public interface ModelInferenceDao {
    void insert(Run run);
    void insertInput(Input input);
    void update(Map<String,Object> values);
    Run run(String id);
    Item item(String id);
    List<Item> list(String workspaceId);
    List<Input> inputs(String runId);
}
