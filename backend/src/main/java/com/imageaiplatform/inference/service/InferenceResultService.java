package com.imageaiplatform.inference.service;

import com.imageaiplatform.artifact.service.ArtifactJsonService;
import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.dataset.service.DatasetVersionService;
import com.imageaiplatform.inference.domain.ModelInference.Input;
import java.io.InputStream;
import java.util.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

@Service
public class InferenceResultService {
    public record Score(String label,Double confidence) {}
    public record Prediction(String imagePath,String checksum,String status,String predictedClass,Double confidence,List<Score> scores,String error) {}
    public record Predictions(Integer schemaVersion,String task,String imagePort,String modelChecksum,List<String> classes,List<Prediction> images) {}
    public record ImageResult(String imagePort,String imageId,String imagePath,String status,String predictedClass,Double confidence,List<Score> scores,String error) {}
    public record Result(List<String> classes,List<ImageResult> images,Map<String,Object> metrics) {}
    public record ImageContent(String mediaType,Long sizeBytes,InputStream contents) {}
    private final ModelInferenceService inference;
    private final DatasetVersionService datasets;
    private final ArtifactService artifacts;
    private final ArtifactJsonService json;
    public InferenceResultService(ModelInferenceService inference,DatasetVersionService datasets,ArtifactService artifacts,ArtifactJsonService json) {
        this.inference=inference;this.datasets=datasets;this.artifacts=artifacts;this.json=json;
    }
    @SuppressWarnings("unchecked")
    @PreAuthorize("@authorizationService.hasPermission('model:inference:read')")
    public Result results(String id) {
        var detail=inference.detail(id);Map<String,Object> metrics=null;Predictions predictions=null;
        for(var file:detail.files()) {
            var artifact=artifacts.artifact(file.artifactId());
            if("image-classification-predictions".equals(artifact.schemaName())&&"predictions.json".equals(file.name())) predictions=json.read(file.artifactId(),file.name(),Predictions.class);
            if("classification-metrics".equals(artifact.schemaName())&&"metrics.json".equals(file.name())) metrics=json.read(file.artifactId(),file.name(),Map.class);
        }
        if(predictions==null) return new Result(List.of(),List.of(),metrics);
        if(!Integer.valueOf(1).equals(predictions.schemaVersion())||!"image-classification".equals(predictions.task())||predictions.images()==null||predictions.classes()==null)
            throw new IllegalArgumentException("지원하는 이미지 분류 결과 규약이 아닙니다.");
        final String port=predictions.imagePort();
        var input=detail.inputs().stream().filter(i->i.portName().equals(port)).findFirst().orElseThrow(()->new IllegalArgumentException("예측 결과의 이미지 입력 포트가 없습니다."));
        var identifiers=new HashMap<String,String>();
        if(input.datasetId()!=null&&("images".equals(input.kind())||"both".equals(input.kind()))) datasets.entries(input.datasetId(),input.versionId()).stream().filter(e->"images".equals(e.kind())).forEach(e->identifiers.put(e.originalFilename(),e.entryId()));
        else if(input.artifactId()!=null) artifacts.files(input.artifactId()).forEach(f->identifiers.put(f.internalName(),f.fileId()));
        var rows=new ArrayList<ImageResult>();var seen=new HashSet<String>();
        for(var row:predictions.images()) {
            if(row.imagePath()==null||!seen.add(row.imagePath())||!("SUCCEEDED".equals(row.status())||"FAILED".equals(row.status()))) throw new IllegalArgumentException("이미지 결과의 경로·상태를 확인해 주세요.");
            if("SUCCEEDED".equals(row.status())&&(row.confidence()==null||!Double.isFinite(row.confidence())||row.confidence()<0||row.confidence()>1||!predictions.classes().contains(row.predictedClass()))) throw new IllegalArgumentException("예측 클래스·신뢰도가 올바르지 않습니다.");
            rows.add(new ImageResult(port,identifiers.get(row.imagePath()),row.imagePath(),row.status(),row.predictedClass(),row.confidence(),row.scores()==null?List.of():row.scores(),row.error()));
        }
        return new Result(predictions.classes(),rows,metrics);
    }
    @PreAuthorize("@authorizationService.hasPermission('model:inference:read')")
    public ImageContent image(String id,String port,String imageId) {
        var detail=inference.detail(id);
        if(results(id).images().stream().noneMatch(r->r.imagePort().equals(port)&&imageId.equals(r.imageId()))) throw new NoSuchElementException("이 추론 결과의 이미지가 아닙니다.");
        Input input=detail.inputs().stream().filter(i->i.portName().equals(port)).findFirst().orElseThrow();
        if(input.datasetId()!=null&&("images".equals(input.kind())||"both".equals(input.kind()))) {
            var entry=datasets.entries(input.datasetId(),input.versionId()).stream().filter(e->"images".equals(e.kind())&&e.entryId().equals(imageId)).findFirst().orElseThrow();
            imageType(entry.mediaType());return new ImageContent(entry.mediaType(),entry.sizeBytes(),datasets.content(input.datasetId(),input.versionId(),"images",imageId).contents());
        }
        var file=artifacts.files(input.artifactId()).stream().filter(f->f.fileId().equals(imageId)).findFirst().orElseThrow();
        imageType(file.mediaType());return new ImageContent(file.mediaType(),file.sizeBytes(),artifacts.content(input.artifactId(),imageId).contents());
    }
    private void imageType(String type) {
        if(!List.of("image/png","image/jpeg","image/gif","image/bmp").contains(type)) throw new IllegalArgumentException("이 파일은 지원하는 원본 이미지 형식이 아닙니다.");
    }
}
