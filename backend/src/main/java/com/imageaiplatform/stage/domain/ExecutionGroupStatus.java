package com.imageaiplatform.stage.domain;

import java.util.List;

public record ExecutionGroupStatus(State state, Long mainPid, List<Long> pids) {
    public enum State { ABSENT, STARTING, RESTARTING, RUNNING, EMPTY, UNKNOWN }
}
