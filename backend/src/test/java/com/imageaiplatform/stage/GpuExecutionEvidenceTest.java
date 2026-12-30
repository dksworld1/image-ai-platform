package com.imageaiplatform.stage;

import com.imageaiplatform.stage.domain.ExecutionGroupStatus;
import com.imageaiplatform.stage.domain.GpuProcessGroup;
import com.imageaiplatform.stage.domain.StageExecutionProperties;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Lease;
import com.imageaiplatform.stage.domain.StageExecutionRows.AttemptRow;
import com.imageaiplatform.stage.domain.StageExecutionRows.GpuAttemptRow;
import com.imageaiplatform.stage.service.GpuExecutionEvidence;
import java.time.OffsetDateTime;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class GpuExecutionEvidenceTest {
    @TempDir Path root;

    @Test void requestsTimeoutForUnknownGroupWithoutReleasingLease() {
        var groups=mock(GpuProcessGroup.class);
        var attempt=mock(AttemptRow.class);
        var gpu=mock(GpuAttemptRow.class);
        var now=OffsetDateTime.now();
        when(attempt.gpu()).thenReturn(gpu);
        when(gpu.executionDeadlineAt()).thenReturn(now.minusSeconds(1));
        when(groups.inspect(any(),anyString(),any())).thenReturn(
                new ExecutionGroupStatus(ExecutionGroupStatus.State.UNKNOWN,null,List.of()));
        var evidence=new GpuExecutionEvidence(new com.imageaiplatform.stage.domain.ExecutionRuntimeSelector(groups,null),null,null);
        var decision=evidence.inspect(attempt,null,"python",now);
        assertThat(decision.stopped()).isFalse();
        assertThat(decision.timedOut()).isTrue();
    }

    @Test void acceptsOnlyMatchingCompletedEvidenceWithinDeadline() throws Exception {
        var groups=mock(GpuProcessGroup.class);
        var settings=mock(StageExecutionProperties.class);
        var now=OffsetDateTime.parse("2026-12-24T00:00:00Z");
        var gpu=new GpuAttemptRow("host","owner",null,"WINDOWS","WINDOWS_JOB","group",null,null,
                now.plusSeconds(10),null,null,"work","run/attempt",null);
        var attempt=mock(AttemptRow.class);
        when(attempt.attemptId()).thenReturn("attempt");
        when(attempt.gpu()).thenReturn(gpu);
        when(settings.workDirectory()).thenReturn(root);
        when(settings.workRootKey()).thenReturn("work");
        when(groups.inspect(any(),anyString(),any())).thenReturn(
                new ExecutionGroupStatus(ExecutionGroupStatus.State.ABSENT,null,List.of()));
        when(groups.closeReady(attempt)).thenReturn(true);
        var dir=Files.createDirectories(root.resolve("run/attempt"));
        var exit=dir.resolve("exit.json");
        var evidence=new GpuExecutionEvidence(new com.imageaiplatform.stage.domain.ExecutionRuntimeSelector(groups,null),null,settings);
        var lease=mock(Lease.class);
        assertThat(evidence.inspect(attempt,lease,"python",now).reason()).isEqualTo("EXIT_MISSING");
        String json="""
                {"attemptId":"attempt","executionGroupId":"group","status":"SUCCEEDED","exitCode":0,
                 "startedAt":"2026-12-24T00:00:00Z","finishedAt":"2026-12-24T00:00:10Z","logCompleted":true}
                """;
        Files.writeString(exit,json.replace("SUCCEEDED","FAILED")
                .replace("\"logCompleted\":true","\"logCompleted\":false,\"error\":\"LOG_FAILED: OSError: disk full\""));
        assertThat(evidence.inspect(attempt,lease,"python",now.plusSeconds(11)).reason()).isEqualTo("LOG_FAILED: OSError: disk full");
        Files.delete(exit);
        Files.createDirectory(exit);
        assertThat(evidence.inspect(attempt,lease,"python",now).stopped()).isFalse();
        Files.delete(exit);
        for(String broken:List.of("{","null",json+"{}",json.replace("2026","bad"),"x".repeat(65537))) {
            Files.writeString(exit,broken);
            var decision=evidence.inspect(attempt,lease,"python",now.plusSeconds(11));
            assertThat(decision.reason()).isEqualTo("EXIT_INVALID");
            assertThat(decision.stopped()).isTrue();
            assertThat(decision.success()).isFalse();
        }
        Files.writeString(exit,json);
        assertThat(evidence.inspect(attempt,lease,"python",now.plusSeconds(11)).success()).isTrue();
        Files.writeString(exit,json.replace("00:00:10Z","00:00:11Z"));
        assertThat(evidence.inspect(attempt,lease,"python",now.plusSeconds(12)).timedOut()).isTrue();
        Files.writeString(exit,json.replace("\"group\"","\"other\""));
        assertThat(evidence.inspect(attempt,lease,"python",now.plusSeconds(11)).reason()).isEqualTo("EXIT_INVALID");
        Files.writeString(exit,json.replace("true","false"));
        assertThat(evidence.inspect(attempt,lease,"python",now.plusSeconds(11)).success()).isFalse();
    }
}
