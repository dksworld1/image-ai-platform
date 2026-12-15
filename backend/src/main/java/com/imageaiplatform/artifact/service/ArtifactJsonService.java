package com.imageaiplatform.artifact.service;

import java.io.IOException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** 모델/결과 화면이 사용하는 작은 JSON 아티팩트 파일을 읽습니다. */
@Service
public class ArtifactJsonService {
    private final ArtifactService artifacts;
    private final JsonMapper json=JsonMapper.builder().build();
    public ArtifactJsonService(ArtifactService artifacts) { this.artifacts=artifacts; }
    public <T> T read(String artifactId,String name,Class<T> type) {
        var file=artifacts.files(artifactId).stream().filter(f->f.internalName().equals(name)).findFirst().orElse(null);
        if(file==null) return null;
        if(file.sizeBytes()>5*1024*1024) throw new IllegalArgumentException("화면 조회용 JSON은 5MB 이하여야 합니다.");
        try(var stream=artifacts.content(artifactId,file.fileId()).contents()) {
            return json.readValue(stream,type);
        } catch(IOException|tools.jackson.core.JacksonException failure) { throw new IllegalArgumentException("아티팩트 JSON을 읽을 수 없습니다.",failure); }
    }
}
