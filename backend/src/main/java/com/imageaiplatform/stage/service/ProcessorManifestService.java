package com.imageaiplatform.stage.service;

import com.imageaiplatform.stage.dao.ProcessorManifestDao;
import com.imageaiplatform.stage.dao.StageDao;
import com.imageaiplatform.stage.domain.ProcessorManifest.*;
import com.imageaiplatform.stage.domain.ProcessorManifestReader;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import com.imageaiplatform.stage.domain.StageConflictException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class ProcessorManifestService {
    @org.springframework.beans.factory.annotation.Value("${app.stage-execution.execution-mode:native}")
    private com.imageaiplatform.stage.domain.ExecutionMode mode;
    private final ProcessorManifestReader reader;private final ProcessorManifestDao dao;private final StageDao spaces;
    private final StageExecutionProperties settings;private final JsonMapper json=JsonMapper.builder().build();
    public ProcessorManifestService(ProcessorManifestReader reader,ProcessorManifestDao dao,StageDao spaces,StageExecutionProperties settings){this.reader=reader;this.dao=dao;this.spaces=spaces;this.settings=settings;}

    @PreAuthorize("@authorizationService.hasPermission('processor:catalog:register')")
    @Transactional("appTransactionManager")
    public Registered register(String workspaceId,String codeRef,String runtimeRef){
        var actor=SecurityContextHolder.getContext().getAuthentication().getName();
        if(workspaceId==null||!Boolean.TRUE.equals(spaces.isManager(workspaceId,actor)))throw new AccessDeniedException("활성 공간 운영자만 모듈을 등록할 수 있습니다.");
        if(mode==com.imageaiplatform.stage.domain.ExecutionMode.DOCKER)
            com.imageaiplatform.stage.domain.DockerClient.validateRef(runtimeRef);
        else if(runtimeRef==null||runtimeRef.isBlank()||runtimeRef.length()>200||settings.runtimes().stream().noneMatch(r->r.runtimeRef().equals(runtimeRef)))
            throw new IllegalArgumentException("DB에 저장할 서버 실행 환경 runtimeRef를 명시해 주세요. 매니페스트 값으로 대체하지 않습니다.");
        var manifest=reader.read(codeRef);
        if(dao.lockWorkspace(workspaceId)==null)throw new AccessDeniedException("활성 공간이 필요합니다.");
        if(Boolean.TRUE.equals(dao.moduleExists(workspaceId,manifest.id())))throw new StageConflictException("같은 공간에 등록된 모듈 ID입니다. 버전마다 새 ID를 지정해 주세요.");
        var processor=dao.family(workspaceId,manifest.familyId());boolean creating=processor==null;
        if(creating)processor=UUID.randomUUID().toString();
        if(Boolean.TRUE.equals(dao.versionExists(processor,manifest.version())))throw new StageConflictException("같은 계열의 배포 버전이 이미 등록돼 있습니다.");
        var registration=new Registration(processor,UUID.randomUUID().toString(),workspaceId,dao.nextVersion(processor),codeRef,runtimeRef,manifest,OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS),actor);
        try {
            if(creating)dao.insertProcessor(registration);else dao.updateProcessor(registration);
            dao.insertVersion(registration,json.writeValueAsString(manifest.parameterDefaults()));
            for(var port:manifest.inputs())dao.insertInput(new PortRegistration(registration,UUID.randomUUID().toString(),port.name(),port.description(),port.required(),json.writeValueAsString(port.constraints())));
            for(var port:manifest.outputs())dao.insertOutput(new PortRegistration(registration,UUID.randomUUID().toString(),port.name(),port.description(),null,json.writeValueAsString(port.constraints())));
        }catch(DuplicateKeyException e){throw new StageConflictException("등록된 모듈 ID 또는 버전과 중복됩니다.");}
        catch(tools.jackson.core.JacksonException e){throw new IllegalArgumentException("매개변수와 포트 제약은 JSON으로 저장할 수 있는 값이어야 합니다.",e);}
        return new Registered(registration.processorId(),registration.processorVersionId(),manifest.id(),manifest.familyId(),manifest.name(),manifest.version(),registration.versionNo(),registration.runtimeRef());
    }
}
