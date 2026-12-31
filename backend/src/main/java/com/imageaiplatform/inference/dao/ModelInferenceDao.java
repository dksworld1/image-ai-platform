package com.imageaiplatform.inference.dao;
import com.imageaiplatform.inference.domain.ModelInference.*;
import java.util.List;
import java.util.Map;
public interface ModelInferenceDao {
    void insert(Run run);
    void insertInput(Input input);
    void update(Map<String,Object> values);
    Run run(String id);
    Run lockRun(String id);
    List<Run> pending();
    Integer claimPreparation(Map<String,Object> values);
    Integer resolveInput(Map<String,Object> values);
    Integer linkPipeline(Map<String,Object> values);
    Run byPipeline(String id);
    Integer linkStage(Map<String,Object> values);
    Integer failPreparation(Map<String,Object> values);
    Item item(String id);
    List<Item> list(String workspaceId);
    List<Input> inputs(String runId);
}
