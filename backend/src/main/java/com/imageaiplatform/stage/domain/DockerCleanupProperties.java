package com.imageaiplatform.stage.domain;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.stage-execution.docker.cleanup")
public record DockerCleanupProperties(Duration absenceConfirmationDuration, Integer absenceConfirmationCount,
                                      List<Recheck> absenceRechecks) {
    public record Recheck(Duration after, Duration interval) {}

    public DockerCleanupProperties {
        if (absenceConfirmationDuration == null || absenceConfirmationDuration.toMillis() < 1
                || absenceConfirmationCount == null || absenceConfirmationCount < 1)
            throw new IllegalArgumentException("Docker 정리 기준 오류");
        if (absenceRechecks == null || absenceRechecks.isEmpty() || !Duration.ZERO.equals(absenceRechecks.getFirst().after()))
            throw new IllegalArgumentException("Docker 미발견 재확인 구간은 0초부터 시작해야 합니다.");
        long previous = -1;
        for (var step : absenceRechecks) {
            if (step.after() == null || step.after().toMillis() <= previous
                    || step.interval() == null || step.interval().toMillis() < 1)
                throw new IllegalArgumentException("Docker 재확인 시작 시각은 오름차순이고 간격은 1ms 이상이어야 합니다.");
            previous = step.after().toMillis();
        }
        absenceRechecks = List.copyOf(absenceRechecks);
    }
}
