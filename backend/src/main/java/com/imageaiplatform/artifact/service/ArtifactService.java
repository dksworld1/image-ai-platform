package com.imageaiplatform.artifact.service;

import com.imageaiplatform.artifact.dao.ArtifactDao;
import com.imageaiplatform.artifact.domain.Artifact;
import com.imageaiplatform.artifact.domain.ArtifactFile;
import com.imageaiplatform.artifact.domain.ArtifactConflictException;
import com.imageaiplatform.storage.domain.ArtifactStorage;
import com.imageaiplatform.storage.domain.ArtifactStorageProperties;
import com.imageaiplatform.workspace.service.WorkspaceService;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Service
public class ArtifactService {
    private static final Logger log = LoggerFactory.getLogger(ArtifactService.class);
    private final ArtifactDao dao;
    private final WorkspaceService workspaces;
    private final ArtifactStorage store;
    private final ArtifactStorageProperties storageSettings;
    private final ApplicationEventPublisher events;

    public ArtifactService(ArtifactDao dao, WorkspaceService workspaces, ArtifactStorage store, ArtifactStorageProperties storageSettings,
            ApplicationEventPublisher events) {
        this.events = events;
        this.dao = dao; this.workspaces = workspaces; this.store = store; this.storageSettings = storageSettings;
    }
    private String actor() { return SecurityContextHolder.getContext().getAuthentication().getName(); }
    private OffsetDateTime now() { return OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS); }
    private String text(String value, int limit, boolean required) {
        if (value == null || value.isBlank()) {
            if (required) throw new IllegalArgumentException("A required value is missing.");
            return null;
        }
        if (value.length() > limit || value.chars().anyMatch(c -> c < 32 || c == 127)) throw new IllegalArgumentException("Invalid text value.");
        return value.trim();
    }
    private String description(String value) {
        if (value != null && value.length() > 2000) throw new IllegalArgumentException("Description is too long.");
        return value == null || value.isBlank() ? null : value;
    }
    @Transactional(value="appTransactionManager",propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void recordOutput(String id,String outputId) {
        dao.recordOutput(id,outputId,actor());
    }

    @Transactional(value="appTransactionManager",propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void recordSnapshot(String id,String dataset,String version,String kind,String label) {
        dao.recordSnapshot(id,dataset,version,kind,label,actor());
    }

    private void member(String workspaceId) {
        if (!workspaces.isMemberOfAll(List.of(workspaceId))) throw new AccessDeniedException("Active workspace membership is required.");
    }
    private Artifact accessibleArtifact(String id, boolean lock) {
        var value = lock ? dao.lockArtifact(id) : dao.artifact(id);
        if (value == null) throw new AccessDeniedException("Artifact is unavailable.");
        member(value.workspaceId()); return value;
    }
    private void verifyFile(ArtifactFile file) {
        try {
            var facts = store.inspect(file.rootKey(), file.relativePath());
            if (!facts.sizeBytes().equals(file.sizeBytes()) || !facts.checksum().equals(file.checksum())) {
                throw new ArtifactConflictException("Artifact file size or checksum does not match.");
            }
        } catch (UncheckedIOException failure) {
            throw new ArtifactConflictException("Artifact file is unavailable.");
        }
    }

    private void writing(Artifact value) {
        if (!"WRITING".equals(value.status())) throw new ArtifactConflictException("Only a WRITING artifact can be changed.");
    }
    @PreAuthorize("@authorizationService.hasPermission('pipeline:artifact:create')")
    @Transactional("appTransactionManager")
    public Artifact createArtifact(String workspaceId, String dataType, String schemaName, String schemaVersion,
            String description, OffsetDateTime retentionUntil, Boolean protectedFlag) {
        workspaceId = text(workspaceId, 36, true); member(workspaceId);
        schemaName = text(schemaName, 200, false); schemaVersion = text(schemaVersion, 100, false);
        if ((schemaName == null) != (schemaVersion == null)) throw new IllegalArgumentException("Schema name and version must be supplied together.");
        var time = now(); var actor = actor();
        var value = new Artifact(UUID.randomUUID().toString(), workspaceId, text(dataType, 100, true), schemaName, schemaVersion,
                "WRITING", description(description), retentionUntil, Boolean.TRUE.equals(protectedFlag), time, time, actor, actor);
        dao.insertArtifact(value); return value;
    }
    @PreAuthorize("@authorizationService.hasPermission('pipeline:artifact:read')")
    @Transactional(value = "appTransactionManager", readOnly = true)
    public Artifact artifact(String id) { return accessibleArtifact(id, false); }
    @PreAuthorize("@authorizationService.hasPermission('pipeline:artifact:read')")
    @Transactional(value = "appTransactionManager", readOnly = true)
    public List<Artifact> artifacts(String workspaceId) { workspaceId = text(workspaceId, 36, true); member(workspaceId); return dao.artifacts(workspaceId); }

    @PreAuthorize("@authorizationService.hasPermission('pipeline:artifact:update')")
    @Transactional("appTransactionManager")
    public ArtifactFile addFile(String id, String internalName, String mediaType, InputStream contents, long size) {
        writing(accessibleArtifact(id, true));
        internalName = text(internalName, 1024, true).replace('\\', '/');
        for (String part : internalName.split("/", -1)) {
            if (part.isBlank() || part.equals(".") || part.equals("..") || part.indexOf(':') >= 0 || part.length() > 255) throw new IllegalArgumentException("Invalid internal filename.");
        }
        mediaType = text(mediaType, 200, false);
        if (mediaType == null) mediaType = "application/octet-stream";
        org.springframework.http.MediaType.parseMediaType(mediaType);
        String fileId = UUID.randomUUID().toString(); String root = store.defaultRoot(); String relativePath = id + "/" + fileId;
        var facts = store.write(root, relativePath, contents, size);
        events.publishEvent(new ArtifactFileWritten(root, relativePath));
        var time = now(); var actor = actor();
        var value = new ArtifactFile(fileId, id, internalName, root, relativePath, mediaType, facts.sizeBytes(), "SHA-256", facts.checksum(), null, time, time, actor, actor);
        dao.insertFile(value); dao.artifactStatus(id, "WRITING", actor);
        return value;
    }
    @PreAuthorize("@authorizationService.hasPermission('pipeline:artifact:read')")
    @Transactional(value = "appTransactionManager", readOnly = true)
    public List<ArtifactFile> files(String id) { accessibleArtifact(id, false); return dao.files(id); }
    public record FileContent(ArtifactFile file, InputStream contents) {}
    @PreAuthorize("@authorizationService.hasPermission('pipeline:artifact:read')")
    @Transactional(value = "appTransactionManager", readOnly = true)
    public FileContent content(String id, String fileId) {
        if (!"AVAILABLE".equals(accessibleArtifact(id, false).status())) throw new ArtifactConflictException("Artifact is not available.");
        var file = dao.file(id, fileId);
        if (file == null || file.deletedAt() != null) throw new NoSuchElementException("Artifact file is unavailable.");
        return new FileContent(file, store.open(file.rootKey(), file.relativePath()));
    }
    private String outputHash(String name) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(name.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    public record PreparedFile(String internalName,String root,String path,Long size,String checksum) {}
    public record PreparedOutput(Boolean protectedFlag,String existingId,List<PreparedFile> files) {}

    /** 실행 파일의 검사와 보호 복사는 DB 행 잠금 전에 수행한다. */
    @PreAuthorize("@authorizationService.hasPermission('pipeline:artifact:update')")
    public PreparedOutput prepareOutput(String attemptId,String portId,String sourceRoot,
            java.util.Map<String,String> expected,boolean protect,String existingId) {
        if(!attemptId.matches("[a-zA-Z0-9-]+") || !portId.matches("[a-zA-Z0-9-]+"))
            throw new IllegalArgumentException("Invalid output identity.");
        var existing=new java.util.HashMap<String,ArtifactFile>();
        if(existingId!=null) {
            var artifact=accessibleArtifact(existingId,false);
            if(!Boolean.valueOf(protect).equals(artifact.protectedFlag()))
                throw new ArtifactConflictException("OUTPUT_PROTECTION_MISMATCH");
            for(var file:dao.files(existingId))
                if(file.deletedAt()!=null || !expected.containsKey(file.internalName())
                        || existing.put(file.internalName(),file)!=null)
                    throw new ArtifactConflictException("Unexpected output file.");
        }
        var files=new java.util.ArrayList<PreparedFile>();
        for(var entry:expected.entrySet()) {
            String name=text(entry.getKey(),1024,true).replace('\\','/');
            for(String part:name.split("/",-1))
                if(part.isBlank()||part.equals(".")||part.equals("..")||part.contains(":")||part.length()>255)
                    throw new IllegalArgumentException("Invalid internal filename.");
            var source=store.inspect(sourceRoot,entry.getValue());
            if(source.sizeBytes()>storageSettings.maxOutputFileSize().toBytes())
                throw new IllegalArgumentException("OUTPUT_FILE_TOO_LARGE");
            var old=existing.get(name);
            if(old!=null && (!source.sizeBytes().equals(old.sizeBytes())||!source.checksum().equals(old.checksum())))
                throw new ArtifactConflictException("OUTPUT_CONTENT_MISMATCH");
            String root=old!=null?old.rootKey():protect?store.defaultRoot():sourceRoot;
            String path=old!=null?old.relativePath():protect?attemptId+"/"+portId+"/"+outputHash(name):entry.getValue();
            ArtifactStorage.Facts stored;
            try { stored=store.inspect(root,path); }
            catch(UncheckedIOException missing) {
                if(!protect || !(missing.getCause() instanceof java.nio.file.NoSuchFileException)) throw missing;
                stored=store.publishOutput(root,path,sourceRoot,entry.getValue());
            }
            if(!source.equals(stored)) throw new ArtifactConflictException("OUTPUT_CONTENT_MISMATCH");
            files.add(new PreparedFile(name,root,path,stored.sizeBytes(),stored.checksum()));
        }
        return new PreparedOutput(protect,existingId,List.copyOf(files));
    }

    /** 검사된 파일 목록과 현재 DB 행을 대조하고 누락 행만 추가한다. */
    @PreAuthorize("@authorizationService.hasPermission('pipeline:artifact:update')")
    @Transactional("appTransactionManager")
    public void commitOutput(String id,PreparedOutput prepared) {
        var artifact=accessibleArtifact(id,true);
        if(!prepared.protectedFlag().equals(artifact.protectedFlag())
                || (prepared.existingId()!=null&&!id.equals(prepared.existingId()))
                || (!"WRITING".equals(artifact.status())&&!"AVAILABLE".equals(artifact.status())))
            throw new ArtifactConflictException("OUTPUT_STATE_CHANGED");
        var expected=new java.util.HashMap<String,PreparedFile>();
        for(var file:prepared.files()) if(expected.put(file.internalName(),file)!=null)
            throw new ArtifactConflictException("Duplicate output file.");
        var found=new java.util.HashSet<String>();
        for(var file:dao.files(id)) {
            var value=expected.get(file.internalName());
            if(file.deletedAt()!=null || value==null || !found.add(file.internalName())
                    || !value.root().equals(file.rootKey()) || !value.path().equals(file.relativePath())
                    || !value.size().equals(file.sizeBytes()) || !value.checksum().equals(file.checksum()))
                throw new ArtifactConflictException("OUTPUT_CONTENT_MISMATCH");
        }
        var at=now();var actor=actor();
        for(var file:prepared.files()) if(!found.contains(file.internalName())) {
            dao.insertFile(new ArtifactFile(UUID.randomUUID().toString(),id,file.internalName(),file.root(),file.path(),
                    "application/octet-stream",file.size(),"SHA-256",file.checksum(),null,at,at,actor,actor));
        }
        if(!"AVAILABLE".equals(artifact.status())) dao.artifactStatus(id,"AVAILABLE",actor);
    }

    @PreAuthorize("@authorizationService.hasPermission('pipeline:artifact:update')")
    @Transactional("appTransactionManager")
    public Artifact completeArtifact(String id) {
        var value = accessibleArtifact(id, true);
        if ("AVAILABLE".equals(value.status())) return value;
        writing(value);
        var files = dao.files(id);
        if (files.isEmpty()) throw new ArtifactConflictException("An artifact requires at least one file.");
        for (var file : files) verifyFile(file);
        dao.artifactStatus(id, "AVAILABLE", actor()); return dao.artifact(id);
    }
    @PreAuthorize("@authorizationService.hasPermission('pipeline:artifact:update')")
    @Transactional("appTransactionManager")
    public Artifact failArtifact(String id) {
        var value = accessibleArtifact(id, true);
        if ("FAILED".equals(value.status())) return value;
        writing(value); dao.artifactStatus(id, "FAILED", actor()); return dao.artifact(id);
    }

    private record ArtifactFileWritten(String root, String relativePath) {}

    @TransactionalEventListener(phase = TransactionPhase.AFTER_ROLLBACK)
    public void removeRolledBackFile(ArtifactFileWritten file) {
        try {
            store.remove(file.root(), file.relativePath());
        } catch (RuntimeException failure) {
            log.warn("Could not remove uncommitted artifact file {}/{}", file.root(), file.relativePath(), failure);
        }
    }
}
