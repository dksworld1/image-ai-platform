package com.imageaiplatform.stage.domain;

import com.imageaiplatform.stage.dao.DockerAttemptDao;
import com.imageaiplatform.stage.domain.ExecutionGroupStatus.State;
import com.imageaiplatform.stage.domain.StageExecutionRows.AttemptRow;
import java.time.Duration;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class DockerExecutionRuntime implements PluginExecutionRuntime {
    private final DockerClient client;
    private final DockerAttemptDao store;

    public DockerExecutionRuntime(DockerClient client,DockerAttemptDao store) {
        this.client=client;
        this.store=store;
    }

    private DockerClient.Target target(AttemptRow attempt) {
        var target=store.job(attempt.attemptId()).target();
        if(!attempt.gpu().executionGroupId().equals(target.name()) || target.id()==null)
            throw new IllegalStateException("승인된 컨테이너가 없습니다.");
        return target;
    }

    public void start(AttemptRow attempt,PythonScriptRunner.Launch launch,Duration remaining) {
        if(remaining.isNegative() || remaining.isZero()) throw new IllegalStateException("실행 기한 만료");
        client.start(target(attempt));
    }

    public ExecutionGroupStatus inspect(AttemptRow attempt,String executable,Duration remaining) {
        var container=client.inspect(target(attempt));
        var state=switch(container.state()) {
            case "running","paused" -> State.RUNNING;
            case "restarting" -> State.RESTARTING;
            case "exited","dead" -> State.EMPTY;
            case "created","absent" -> State.ABSENT;
            default -> State.UNKNOWN;
        };
        return new ExecutionGroupStatus(state,null,List.of());
    }

    @Override public String cgroupId(AttemptRow attempt) { return target(attempt).id(); }

    public void stop(AttemptRow attempt,String executable) {
        client.stop(target(attempt));
    }
}
