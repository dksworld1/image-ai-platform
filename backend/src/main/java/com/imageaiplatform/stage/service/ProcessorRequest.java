package com.imageaiplatform.stage.service;

import com.imageaiplatform.artifact.domain.Artifact;
import com.imageaiplatform.artifact.domain.ArtifactConflictException;
import com.imageaiplatform.artifact.domain.ArtifactFile;
import com.imageaiplatform.stage.dao.StageExecutionDao;
import com.imageaiplatform.stage.domain.StageRows.PortRow;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** CPU와 GPU 실행기가 공유하는 Python 요청과 출력 검증용 포트 정보입니다. */
record ProcessorRequest(Map<String,Object> body, Map<String,String> outputDirs, List<Map<String,Object>> outputPorts) {
    static final JsonMapper JSON = JsonMapper.builder().build();

    static Map<String,Object> object(String value) {
        return JSON.readValue(value, new TypeReference<Map<String,Object>>() {});
    }

    static ProcessorRequest create(Path directory, String contractVersion, Map<String,Object> parameters,
            Map<String,Object> inputs, List<PortRow> in, List<PortRow> out, StageExecutionDao dao) throws IOException {
        var dirs = new LinkedHashMap<String,String>();
        var ports = new ArrayList<Map<String,Object>>();
        for (var port : out) {
            if (!port.portName().matches("[a-zA-Z][a-zA-Z0-9_-]*"))
                throw new IllegalArgumentException("출력 포트 이름 형식을 확인해 주세요.");
            var constraints = dao.outputConstraints(port.portId());
            var required = constraints == null || !Boolean.FALSE.equals(object(constraints).get("required"));
            ports.add(Map.of("name", port.portName(), "required", required));
            var relative = "outputs/" + port.portName();
            Files.createDirectories(directory.resolve(relative));
            dirs.put(port.portName(), relative);
        }
        var body = new LinkedHashMap<String,Object>();
        body.put("contractVersion", contractVersion);
        body.put("parameters", parameters);
        body.put("inputs", inputs);
        body.put("outputs", dirs);
        body.put("ports", Map.of("inputs", in.stream().map(p -> Map.of("name", p.portName(),
                "required", Boolean.TRUE.equals(p.required()))).toList(), "outputs", ports));
        return new ProcessorRequest(body, dirs, ports);
    }

    static Map<String,Object> copyInput(Path directory, int index, Artifact artifact, List<ArtifactFile> files,
            Function<ArtifactFile,InputStream> open) throws IOException {
        var prefix = "inputs/" + index;
        Files.createDirectories(directory.resolve(prefix));
        var manifest = new ArrayList<Map<String,Object>>();
        for (var file : files) {
            if (file.deletedAt() != null || !artifact.artifactId().equals(file.artifactId())
                    || !file.fileId().matches("[a-zA-Z0-9_-]+"))
                throw new IllegalArgumentException("입력 파일을 사용할 수 없습니다.");
            var relative = prefix + "/" + file.fileId();
            var path = directory.resolve(relative);
            try (var source = open.apply(file)) {
                Files.copy(source, path);
            }
            MessageDigest digest;
            try {
                digest = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException failure) {
                throw new IllegalStateException(failure);
            }
            try (var copy = new DigestInputStream(Files.newInputStream(path), digest)) {
                var size = copy.transferTo(OutputStream.nullOutputStream());
                if (size != file.sizeBytes() || !HexFormat.of().formatHex(digest.digest()).equals(file.checksum()))
                    throw new ArtifactConflictException("입력 파일 검증에 실패했습니다.");
            }
            if (!path.toFile().setReadOnly()) throw new IOException("입력 복사본을 읽기 전용으로 만들 수 없습니다.");
            manifest.add(Map.of("path", relative, "internalName", file.internalName(), "mediaType", file.mediaType(),
                    "sizeBytes", file.sizeBytes(), "checksum", file.checksum()));
        }
        return Map.of("artifactId", artifact.artifactId(), "dataType", artifact.dataType(), "files", manifest);
    }
}
