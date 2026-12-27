package com.imageaiplatform.stage.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class GroupCommandTest {
    private final Logger logger = (Logger) LoggerFactory.getLogger(GroupCommand.class);
    private final ListAppender<ILoggingEvent> events = new ListAppender<>();
    private GroupCommand command;

    @BeforeEach void setup() {
        var settings = mock(StageExecutionProperties.class);
        var timeout = Duration.ofSeconds(10);
        when(settings.processGroup()).thenReturn(new StageExecutionProperties.ProcessGroup(
                StageExecutionProperties.ProcessGroupMode.AUTO, timeout, timeout));
        command = new GroupCommand(settings);
        events.start();
        logger.addAppender(events);
    }

    @AfterEach void detach() {
        logger.detachAppender(events);
        events.stop();
    }

    private List<String> child(String mode) {
        return List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), GroupCommandTest.class.getName(), mode);
    }

    public static void main(String[] args) throws Exception {
        System.err.print("diagnostic");
        System.err.flush();
        if ("timeout".equals(args[0])) Thread.sleep(30000);
        if ("fail".equals(args[0])) {
            System.err.print("x".repeat(1024 * 1024));
            System.exit(17);
        }
        System.out.print("{}");
    }

    @Test void separatesWarningFromJson() {
        assertThat(command.run(child("ok"))).isEqualTo("{}");
        assertThat(events.list).anyMatch(e -> e.getLevel() == Level.WARN && e.getFormattedMessage().contains("diagnostic"));
    }

    @Test void drainsLargeErrorAndLogsBoundedFailure() {
        assertThatThrownBy(() -> command.run(child("fail"))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("종료 코드 17").hasMessageContaining("diagnostic")
                .hasMessageContaining("64 KiB").satisfies(e -> assertThat(e.getMessage().length()).isLessThan(67000));
        assertThat(events.list).anyMatch(e -> e.getLevel() == Level.ERROR && e.getFormattedMessage().contains("diagnostic"));
    }

    @Test void reportsPartialErrorOnTimeout() {
        assertThatThrownBy(() -> command.run(child("timeout"), Duration.ofSeconds(3)))
                .hasMessageContaining("시간 초과").hasMessageContaining("diagnostic");
        assertThat(events.list).anyMatch(e -> e.getLevel() == Level.ERROR && e.getFormattedMessage().contains("시간 초과"));
    }

    @Test void logsStartFailureWithoutArguments() {
        assertThatThrownBy(() -> command.run(List.of("missing-image-ai-test-executable", "private-arg")))
                .hasMessageContaining("시작 실패").hasMessageNotContaining("private-arg");
        assertThat(events.list).anyMatch(e -> e.getLevel() == Level.ERROR && e.getFormattedMessage().contains("시작 실패"));
    }
}
