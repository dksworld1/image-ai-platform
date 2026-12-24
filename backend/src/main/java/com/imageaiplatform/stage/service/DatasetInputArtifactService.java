package com.imageaiplatform.stage.service;

import com.imageaiplatform.artifact.service.ArtifactService;
import com.imageaiplatform.dataset.service.DatasetVersionService;
import java.io.IOException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 업무 접수에서 고정 데이터셋 버전을 스테이지 입력 아티팩트로 변환한다. */
@Service
public class DatasetInputArtifactService {
    private final DatasetVersionService datasets;
    private final ArtifactService artifacts;
    private final ProcessorAccessService access;

    public DatasetInputArtifactService(DatasetVersionService datasets,ArtifactService artifacts,ProcessorAccessService access) {
        this.datasets=datasets;this.artifacts=artifacts;this.access=access;
    }

    @Transactional("appTransactionManager")
    public String create(String workspace,String dataset,String version,String kind) {
        var actor=SecurityContextHolder.getContext().getAuthentication().getName();
        access.checkDataset(actor,workspace,dataset,version);
        if(kind==null || !java.util.List.of("images","files").contains(kind))
            throw new IllegalArgumentException("입력 종류는 images 또는 files여야 합니다.");
        var entries=datasets.entries(dataset,version).stream().filter(e->kind.equals(e.kind())).toList();
        if(entries.isEmpty()) throw new IllegalArgumentException("선택한 종류의 데이터셋 파일이 없습니다.");
        var artifact=artifacts.createArtifact(workspace,"dataset",null,null,"데이터셋 버전 입력: "+version,null,false);
        for(var entry:entries) {
            try(var content=datasets.content(dataset,version,kind,entry.entryId()).contents()) {
                artifacts.addFile(artifact.artifactId(),entry.originalFilename(),entry.mediaType(),content,entry.sizeBytes());
            } catch(IOException failure) {
                throw new IllegalStateException("데이터셋 입력을 고정할 수 없습니다.",failure);
            }
        }
        artifacts.completeArtifact(artifact.artifactId());
        return artifact.artifactId();
    }
}
