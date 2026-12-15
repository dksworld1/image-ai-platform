package com.imageaiplatform.training.domain;
import java.time.OffsetDateTime;
import java.util.Map;
public final class ModelCatalog {
    private ModelCatalog() {}
    public record Choice(String artifactId,String trainingRunId,String name,String datasetName,Integer datasetVersionNumber,
            String stageName,Integer stageVersionNumber,OffsetDateTime createdAt) {}
    public record Detail(Choice item,Map<String,Object> metadata) {}
}
