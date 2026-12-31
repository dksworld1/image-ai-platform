package com.imageaiplatform.artifact.dao.impl;

import com.imageaiplatform.artifact.dao.ArtifactDao;
import com.imageaiplatform.artifact.domain.Artifact;
import com.imageaiplatform.artifact.domain.ArtifactFile;
import java.util.List;
import com.imageaiplatform.artifact.domain.Provenance.*;
import java.util.Map;
import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Repository;

@Repository
public class MyBatisArtifactDao implements ArtifactDao {
    private final SqlSession session;
    public MyBatisArtifactDao(@Qualifier("appSqlSessionTemplate") SqlSession session) { this.session = session; }
    @Override public void recordOutput(String id,String outputId,String actor) {
        var params=Map.of("id",id,"output",outputId,"actor",actor);
        if(session.insert("artifact.recordOutput",params)==0 &&
                !Boolean.TRUE.equals(session.selectOne("artifact.sameOutput",params)))
            throw new IllegalStateException("기존 아티팩트 생성 출처와 일치하지 않습니다.");
    }
    @Override public void recordSnapshot(String id,String dataset,String version,String kind,String label,String actor) {
        var params=new java.util.HashMap<String,Object>();
        params.put("id",id); params.put("dataset",dataset); params.put("version",version);
        params.put("kind",kind); params.put("label",label); params.put("actor",actor);
        if(session.insert("artifact.recordSnapshot",params)!=1)
            throw new IllegalStateException("아티팩트 원본 버전을 확인할 수 없습니다.");
    }
    @Override public List<Summary> summaries(Map<String,Object> params) { return session.selectList("provenance.summaries",params); }
    @Override public List<Link> links(Map<String,Object> params) { return session.selectList("provenance.links",params); }
    @Override public List<FileInfo> fileItems(Map<String,Object> params) { return session.selectList("provenance.fileItems",params); }
    @Override public Stats stats(String id) { return session.selectOne("provenance.stats",id); }
    @Override public void insertArtifact(Artifact value) { session.insert("artifact.insertArtifact", value); }
    @Override public Artifact artifact(String id) { return session.selectOne("artifact.artifact", id); }
    @Override public Artifact lockArtifact(String id) { return session.selectOne("artifact.lockArtifact", id); }
    @Override public List<Artifact> artifacts(String workspaceId) { return session.selectList("artifact.artifacts", workspaceId); }
    @Override public void insertFile(ArtifactFile value) { session.insert("artifact.insertFile", value); }
    @Override public List<ArtifactFile> files(String id) { return session.selectList("artifact.files", id); }
    @Override public ArtifactFile file(String artifactId, String fileId) { return session.selectOne("artifact.file", Map.of("artifactId", artifactId, "fileId", fileId)); }
    @Override public void artifactStatus(String id, String status, String actor) { session.update("artifact.artifactStatus", Map.of("id", id, "status", status, "actor", actor)); }
}
