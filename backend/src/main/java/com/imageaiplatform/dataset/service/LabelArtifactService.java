package com.imageaiplatform.dataset.service;

import com.imageaiplatform.dataset.domain.DatasetLabelSnapshot;
import com.imageaiplatform.artifact.domain.Artifact;
import com.imageaiplatform.artifact.service.ArtifactService;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.json.JsonMapper;

/** 학습과 평가가 동일한 라벨 스냅샷 파일 계약을 사용합니다. */
@Service
public class LabelArtifactService {
    private final DatasetVersionService datasets;
    private final DatasetLabelService labels;
    private final ArtifactService artifacts;
    private final JsonMapper json=JsonMapper.builder().build();
    public LabelArtifactService(DatasetVersionService datasets, DatasetLabelService labels, ArtifactService artifacts) {
        this.datasets=datasets; this.labels=labels; this.artifacts=artifacts;
    }
    @Transactional(value="appTransactionManager",isolation=Isolation.REPEATABLE_READ)
    public Artifact create(String workspaceId,String datasetId,String versionId,String labelId) {
        if(datasets.targets().stream().noneMatch(d->d.datasetId().equals(datasetId)&&d.workspaceId().equals(workspaceId)))
            throw new org.springframework.security.access.AccessDeniedException("같은 공간의 데이터셋을 선택해 주세요.");
        var entries=datasets.entries(datasetId,versionId).stream().filter(e->"images".equals(e.kind())).toList();
        require(!entries.isEmpty(),"이미지가 있는 데이터셋 버전이 필요합니다.");
        var snapshot=labels.detail(datasetId,versionId,labelId);
        var assigned=new HashMap<String,DatasetLabelSnapshot.Image>();snapshot.images().forEach(image->assigned.put(image.imageId(),image));
        require(entries.stream().allMatch(e->assigned.containsKey(e.entryId())&&!assigned.get(e.entryId()).labels().isEmpty()),"모든 이미지의 라벨을 입력한 버전을 선택해 주세요.");
        var images=new ArrayList<Map<String,Object>>();var csv=new StringBuilder("image_id,image_path,label,image_attributes_json,label_attributes_json\r\n");
        for(var entry:entries){
            var image=assigned.get(entry.entryId());var value=new LinkedHashMap<String,Object>();
            value.put("checksum",checksum(datasetId,versionId,entry.entryId()));value.put("imageId",entry.entryId());value.put("imagePath",entry.originalFilename());value.put("attributesJson",image.attributesJson());value.put("labels",image.labels());images.add(value);
            for(var assignment:image.labels())csv.append(csv(entry.entryId())).append(',').append(csv(entry.originalFilename())).append(',').append(csv(assignment.name())).append(',')
                .append(csv(image.attributesJson())).append(',').append(csv(assignment.attributesJson())).append("\r\n");
        }
        var payload=new LinkedHashMap<String,Object>();payload.put("schemaVersion",1);payload.put("datasetId",datasetId);payload.put("datasetVersionId",versionId);
        payload.put("labelVersion",snapshot.version());payload.put("classes",snapshot.labels());payload.put("images",images);
        var artifact=artifacts.createArtifact(workspaceId,"labels","image-label-mapping","1","실행 시점 라벨 스냅샷",null,false);
        addFile(artifact.artifactId(),"labels.json","application/json",json.writeValueAsBytes(payload));
        addFile(artifact.artifactId(),"labels.csv","text/csv",csv.toString().getBytes(StandardCharsets.UTF_8));
        artifacts.recordSnapshot(artifact.artifactId(),datasetId,versionId,null,labelId);
        artifacts.completeArtifact(artifact.artifactId());
        return artifact;
    }
    private String checksum(String datasetId,String versionId,String imageId) {
        try(var stream=datasets.content(datasetId,versionId,"images",imageId).contents()) {
            var digest=java.security.MessageDigest.getInstance("SHA-256");byte[] buffer=new byte[8192];int n;
            while((n=stream.read(buffer))!=-1) digest.update(buffer,0,n);
            return java.util.HexFormat.of().formatHex(digest.digest());
        } catch(java.io.IOException|java.security.NoSuchAlgorithmException failure) { throw new IllegalStateException("라벨 이미지 체크섬을 만들 수 없습니다.",failure); }
    }
    private void addFile(String artifact,String name,String type,byte[] contents) {
        artifacts.addFile(artifact,name,type,new ByteArrayInputStream(contents),(long)contents.length);
    }
    private static String csv(String value) { return "\""+(value==null?"":value.replace("\"","\"\""))+"\""; }
    private static void require(boolean valid,String message) { if(!valid) throw new IllegalArgumentException(message); }
}
