package com.imageaiplatform.stage.domain;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/** 모듈 최상위 manifest.yaml의 등록 계약. runtimeRef는 참고값이며 실행 환경을 결정하지 않습니다. */
public record ProcessorManifest(String id,String familyId,String name,String version,String description,
        String executionType,String entryPoint,String contractVersion,String runtimeRef,Boolean gpuRequired,
        List<Input> inputs,List<Output> outputs,Map<String,Object> parameterDefaults) {
    public record Input(String name,String description,Boolean required,Map<String,Object> constraints) {}
    public record Output(String name,String description,Map<String,Object> constraints) {}
    public record Registration(String processorId,String processorVersionId,String workspaceId,Integer versionNo,
            String codeRef,String runtimeRef,ProcessorManifest manifest,OffsetDateTime now,String actor) {}
    public record PortRegistration(Registration registration,String portId,String name,String description,
            Boolean required,String constraintsJson) {}
    public record Registered(String processorId,String processorVersionId,String moduleId,String familyId,
            String name,String moduleVersion,Integer versionNo,String runtimeRef) {}
}
