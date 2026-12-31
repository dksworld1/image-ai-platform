package com.imageaiplatform.stage.service;

import com.imageaiplatform.artifact.dao.ArtifactDao;
import com.imageaiplatform.stage.dao.StageDao;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Lease;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import com.imageaiplatform.stage.domain.StageExecutionRows.AttemptRow;
import com.imageaiplatform.stage.domain.StageExecutionRows.ProcessorRunRow;
import com.imageaiplatform.stage.domain.StageExecutionRows.RunRow;
import com.imageaiplatform.storage.domain.ArtifactStorage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;

/** 권한 확인과 STARTING 커밋 후, DB에 확정된 시도의 원본 아티팩트 경로를 참조합니다. */
@Service
public class GpuInputPreparation {
    private final StageDao definitions;
    private final StageExecutionDao runs;
    private final ArtifactDao artifacts;
    private final ArtifactStorage storage;
    private final StageExecutionProperties settings;

    public GpuInputPreparation(StageDao definitions, StageExecutionDao runs, ArtifactDao artifacts,
            ArtifactStorage storage, StageExecutionProperties settings) {
        this.definitions = definitions;
        this.runs = runs;
        this.artifacts = artifacts;
        this.storage = storage;
        this.settings = settings;
    }

    public void prepare(RunRow run, ProcessorRunRow processor, AttemptRow attempt, Lease lease) throws IOException {
        if (lease!=null && (!"STARTING".equals(lease.state()) || !run.runId().equals(processor.runId())
                || !processor.processorRunId().equals(attempt.processorRunId()) || !attempt.attemptId().equals(lease.attemptId())))
            throw new IllegalArgumentException("GPU 임대와 실행 시도가 일치하지 않습니다.");
        var version = processor.processorVersionId();
        var plugin = runs.runPlugin(processor.processorRunId());
        if (plugin == null || (lease!=null)!=Boolean.TRUE.equals(plugin.gpuRequired()) || !"PYTHON_SCRIPT".equals(plugin.executionType())
                || !"2".equals(plugin.contractVersion()))
            throw new IllegalArgumentException("지원하지 않는 GPU 실행 계약입니다.");
        var directory = createDirectory(run, attempt);
        var bindings = new HashMap<String,String>();
        for (var input : runs.attemptInputs(run.runId())) {
            if (attempt.attemptId().equals(input.attemptId()))
                bindings.put(input.processorInputId(), input.artifactId());
        }
        var ports = definitions.processorInputs(version);
        var inputs = new LinkedHashMap<String,Object>();
        for (var port : ports) {
            var id = bindings.remove(port.portId());
            if (id == null && !Boolean.TRUE.equals(port.required())) continue;
            var artifact = id == null ? null : artifacts.artifact(id);
            if (artifact == null || !run.workspaceId().equals(artifact.workspaceId()) || !"AVAILABLE".equals(artifact.status()))
                throw new IllegalArgumentException("실행 공간의 입력 아티팩트를 사용할 수 없습니다.");
            var files = artifacts.files(id);
            if (files.isEmpty()) throw new IllegalArgumentException("입력 아티팩트에 파일이 없습니다.");
            try {
                inputs.put(port.portName(), ProcessorRequest.referenceInput(artifact, files,
                        file -> "DOCKER".equals(run.executionMode())
                                ? "/artifacts/" + file.rootKey() + "/" + file.relativePath()
                                : storage.resolvePath(file.rootKey(),file.relativePath()).toAbsolutePath().normalize().toString()));
            } catch (UncheckedIOException failure) {
                throw failure.getCause();
            }
        }
        if (!bindings.isEmpty()) throw new IllegalArgumentException("선언되지 않은 입력 포트입니다.");
        var parameters = ProcessorRequest.object(processor.parametersJson());
        var request = ProcessorRequest.create(directory, plugin.contractVersion(), parameters, inputs, ports,
                definitions.processorOutputs(version), runs).body();
        if(lease!=null && !"DOCKER".equals(run.executionMode())) request.put("gpu", Map.of("leaseId", lease.leaseId(), "deviceUuid", lease.gpuUuid(), "reservedMiB", lease.reservedMib()));
        var logging = settings.pluginLogging();
        var options = new LinkedHashMap<String,Object>();
        options.put("level", logging.level());
        options.put("maxFileSizeMiB", logging.maxFileSizeMib());
        options.put("maxTotalSizeMiB", logging.maxTotalSizeMib());
        request.put("execution", Map.of("logging", options));
        Files.write(directory.resolve("request.json"), ProcessorRequest.JSON.writeValueAsBytes(request), StandardOpenOption.CREATE_NEW);
        var scripts="DOCKER".equals(run.executionMode())
                ? Files.createDirectory(directory.resolveSibling(attempt.attemptId()+"-runtime")) : directory;
        for (String script : new String[]{"plugin_runner.py", "plugin_logs.py", "plugin_supervisor.py", "windows_job.py"}) {
            try (var source = GpuInputPreparation.class.getResourceAsStream("/python/" + script)) {
                if (source == null) throw new IOException("공통 실행 파일이 없습니다: " + script);
                Files.copy(source, scripts.resolve(script));
            }
        }
        Files.createFile(directory.resolve("launch.ready"));
    }

    private Path createDirectory(RunRow run, AttemptRow attempt) throws IOException {
        if (attempt.gpu() == null || !run.runId().matches("[a-zA-Z0-9_-]+") || !attempt.attemptId().matches("[a-zA-Z0-9_-]+")
                || (!("stage-" + run.runId() + "/attempt-" + attempt.attemptId()).equals(attempt.gpu().workRelativePath())
                && !(run.runId() + "/" + attempt.attemptId()).equals(attempt.gpu().workRelativePath())))
            throw new IllegalArgumentException("실행 시도 작업 경로가 일치하지 않습니다.");
        var root = Files.createDirectories(settings.workDirectory()).toRealPath();
        var parent = Files.createDirectories(root.resolve(attempt.gpu().workRelativePath().split("/")[0]));
        if (!parent.toRealPath().equals(parent)) throw new IllegalArgumentException("실행 작업 경로가 변경되었습니다.");
        return Files.createDirectory(parent.resolve(attempt.gpu().workRelativePath().split("/")[1]));
    }
}
