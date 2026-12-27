package com.imageaiplatform.stage.domain;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.imageaiplatform.stage.domain.GpuDiscovery.Candidate;
import com.imageaiplatform.stage.domain.StageExecutionProperties.ProcessGroup;
import com.imageaiplatform.stage.domain.StageExecutionProperties.ProcessGroupMode;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GpuDiscoveryTest {
    private static final String FIRST_UUID = "GPU-12345678-1234-1234-1234-123456789abc";
    private static final String SECOND_UUID = "GPU-23456789-1234-1234-1234-123456789abc";
    private static final String VALID_ROW = FIRST_UUID + ", NVIDIA RTX A6000, 49140";

    @Test
    void returnsGpuUuidNameAndTotalMibFromSuccessfulQuery() throws InterruptedException {
        String output = VALID_ROW + "\r\n" + SECOND_UUID + ", \"NVIDIA GPU, OEM \"\"Edition\"\"\", 24564\r\n";
        var process = completedProcess(output, 0);

        assertThat(discovery(Duration.ofSeconds(2)).devices(process)).containsExactly(
                new Candidate(FIRST_UUID, "NVIDIA RTX A6000", 49140L),
                new Candidate(SECOND_UUID, "NVIDIA GPU, OEM \"Edition\"", 24564L));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "invalid UUID, NVIDIA GPU, 24564",
            SECOND_UUID + ", NVIDIA GPU, N/A",
            SECOND_UUID + ", NVIDIA GPU, 0",
            SECOND_UUID + ", NVIDIA GPU, 9223372036854775808",
            SECOND_UUID + ", , 24564",
            VALID_ROW
    })
    void rejectsEntireQueryWhenAnyRowIsInvalid(String malformedRow) throws InterruptedException {
        var process = completedProcess(VALID_ROW + "\n" + malformedRow + "\n", 0);

        assertThat(discovery(Duration.ofSeconds(2)).devices(process)).isEmpty();
    }

    @Test
    void rejectsOutputFromFailedProcess() throws InterruptedException {
        assertThat(discovery(Duration.ofSeconds(2)).devices(completedProcess(VALID_ROW, 1))).isEmpty();
    }

    @Test
    void timesOutWhenReadingProcessOutputBlocks() throws Exception {
        var process = mock(Process.class);
        when(process.getErrorStream()).thenReturn(InputStream.nullInputStream());
        var handle = mock(ProcessHandle.class);
        var stdout = mock(InputStream.class);
        var blocked = new CountDownLatch(1);
        when(process.isAlive()).thenReturn(true);
        when(process.toHandle()).thenReturn(handle);
        when(process.getInputStream()).thenReturn(stdout);
        when(stdout.readAllBytes()).thenAnswer(call -> {
            blocked.await();
            return new byte[0];
        });

        assertTimeoutPreemptively(Duration.ofSeconds(3), () ->
                assertThat(discovery(Duration.ofMillis(250)).devices(process)).isEmpty());
        verify(stdout).readAllBytes();
        verify(handle).destroyForcibly();
    }

    @Test
    void preservesInterruptionAndStopsTheProcess() {
        var process = mock(Process.class);
        when(process.getErrorStream()).thenReturn(InputStream.nullInputStream());
        var handle = mock(ProcessHandle.class);
        when(process.isAlive()).thenReturn(true);
        when(process.toHandle()).thenReturn(handle);
        var discovery = discovery(Duration.ofSeconds(2));

        Thread.currentThread().interrupt();
        try {
            assertThat(discovery.devices(process)).isEmpty();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        verify(handle).destroyForcibly();
    }

    private static GpuDiscovery discovery(Duration timeout) {
        var properties = mock(StageExecutionProperties.class);
        when(properties.processGroup()).thenReturn(new ProcessGroup(ProcessGroupMode.AUTO, Duration.ofSeconds(1), timeout));
        return new GpuDiscovery(properties);
    }

    private static Process completedProcess(String output, int exitCode) throws InterruptedException {
        var process = mock(Process.class);
        when(process.getErrorStream()).thenReturn(InputStream.nullInputStream());
        when(process.getInputStream()).thenReturn(new ByteArrayInputStream(output.getBytes(UTF_8)));
        when(process.waitFor()).thenReturn(exitCode);
        return process;
    }
}
