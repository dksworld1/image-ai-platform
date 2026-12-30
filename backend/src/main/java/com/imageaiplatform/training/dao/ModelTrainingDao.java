package com.imageaiplatform.training.dao;
import com.imageaiplatform.training.domain.ModelTraining.*;
import java.util.List;
import java.util.Map;
public interface ModelTrainingDao {
    List<com.imageaiplatform.training.domain.ModelCatalog.Choice> models(String workspaceId);
    List<Output> outputs(String runId);
    void insert(Run run);
    void insertInput(Input input);
    List<Input> inputs(String runId);
    Integer resolveInput(Map<String,Object> values);
    Integer update(Map<String,Object> values);
    Run run(String runId);
    Run lockRun(String runId);
    Run byPipeline(String pipelineRunId);
    List<Run> pending(List<String> waiting);
    Integer claimPreparation(Map<String,Object> values);
    Integer setImage(Map<String,Object> values);
    String lockMember(Run run);
    String trainingVersion(Run run);
    Integer linkPipeline(Map<String,Object> values);
    Integer failPreparation(Map<String,Object> values);
    Item item(String runId);
    List<Item> list(String workspaceId);
}
