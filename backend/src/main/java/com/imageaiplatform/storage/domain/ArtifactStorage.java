package com.imageaiplatform.storage.domain;

import java.io.InputStream;
import java.nio.file.Path;

public interface ArtifactStorage {
    record Facts(Long sizeBytes, String checksum) {}

    String defaultRoot();

    Path resolvePath(String rootKey, String relativePath);

    Facts write(String rootKey, String relativePath, InputStream input, long declaredSize);

    Facts writeOutput(String rootKey, String relativePath, InputStream input, long declaredSize);

    Facts publishOutput(String rootKey, String relativePath, String sourceRoot, String sourcePath);

    InputStream open(String rootKey, String relativePath);

    Facts inspect(String rootKey, String relativePath);

    void remove(String rootKey, String relativePath);
}
