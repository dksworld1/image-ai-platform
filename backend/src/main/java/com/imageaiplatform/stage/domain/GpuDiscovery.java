package com.imageaiplatform.stage.domain;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class GpuDiscovery {
    private static final Pattern DEVICE_ROW = Pattern.compile(
            "\\s*(GPU-[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12})\\s*,\\s*"
                    + "(?:\"((?:[^\"]|\"\")*)\"|([^,\"]+))\\s*,\\s*([0-9]+)\\s*");

    private final Duration commandTimeout;

    public GpuDiscovery(StageExecutionProperties properties) {
        commandTimeout = properties.processGroup().commandTimeout();
    }

    public List<Candidate> devices() {
        try {
            return devices(new ProcessBuilder("nvidia-smi", "--query-gpu=uuid,name,memory.total",
                    "--format=csv,noheader,nounits")
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start());
        } catch (IOException unavailable) {
            return List.of();
        }
    }

    List<Candidate> devices(Process process) {
        try {
            return parse(GroupCommand.read(process, commandTimeout));
        } catch (IllegalStateException failed) {
            return List.of();
        }
    }

    private static List<Candidate> parse(String output) {
        var candidates = new ArrayList<Candidate>();
        var uuids = new HashSet<String>();
        try {
            for (String line : output.lines().toList()) {
                if (line.isBlank()) {
                    continue;
                }
                var row = DEVICE_ROW.matcher(line);
                if (!row.matches() || !uuids.add(row.group(1))) {
                    return List.of();
                }
                String name = (row.group(2) == null ? row.group(3) : row.group(2).replace("\"\"", "\"")).strip();
                long totalMib = Long.parseLong(row.group(4));
                if (name.isEmpty() || name.length() > 255 || totalMib <= 0) {
                    return List.of();
                }
                candidates.add(new Candidate(row.group(1), name, totalMib));
            }
        } catch (NumberFormatException invalidMemory) {
            return List.of();
        }
        return List.copyOf(candidates);
    }

    public record Candidate(String uuid, String name, Long totalMib) {}
}
