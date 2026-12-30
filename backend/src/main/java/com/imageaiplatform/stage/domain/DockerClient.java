package com.imageaiplatform.stage.domain;

import com.imageaiplatform.stage.domain.PythonScriptRunner.Launch;
import com.imageaiplatform.stage.domain.GpuLeaseRows.Lease;
import com.imageaiplatform.storage.domain.ArtifactStorageProperties;
import java.nio.file.Path;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class DockerClient {
    private static final Logger log = LoggerFactory.getLogger(DockerClient.class);
    public record Target(String attempt, String name, String daemon, String image, String id, String lease) {}
    public record Container(String id,String state) {}
    private final GroupCommand commands;
    private final String root,python,identity;
    private final long grace;
    private final java.time.Duration stopTimeout;
    private final JsonMapper json=JsonMapper.builder().build();
    private final ArtifactStorageProperties artifacts;

    public DockerClient(GroupCommand commands,StageExecutionProperties settings,
            @Value("${app.stage-execution.docker.image-root:image-ai}") String root,
            @Value("${app.stage-execution.docker.python:python}") String python,
            @Value("${app.stage-execution.docker.os.user}") String user,
            @Value("${app.stage-execution.docker.os.group}") String group,
            ArtifactStorageProperties artifacts) {
        this.commands=commands;
        this.root=root.replaceFirst("/+$","");
        if(!this.root.matches("[a-z0-9]+(?:[._/-][a-z0-9]+)*") || python.isBlank())
            throw new IllegalArgumentException("Docker 이미지 루트와 Python 명령을 확인하세요.");
        this.python=python;
        String account="[a-zA-Z0-9_][a-zA-Z0-9_.-]*";
        if(!user.matches(account) || !group.matches(account) || user.matches("0+|root"))
            throw new IllegalArgumentException("Docker os.user는 비루트 사용자로, os.group은 그룹 이름 또는 번호로 지정하세요.");
        identity=user+":"+group;
        this.artifacts=artifacts;
        grace=settings.processGroup().terminationGracePeriod().toSeconds();
        stopTimeout=settings.processGroup().commandTimeout().plusSeconds(grace);
    }

    public static void validateRef(String ref) {
        if(ref==null || ref.length()>200 || !ref.matches("[a-z0-9]+(?:[._/-][a-z0-9]+)*(?::[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}|@sha256:[0-9a-f]{64})"))
            throw new IllegalArgumentException("태그가 있는 로컬 이미지 상대 참조가 필요합니다.");
    }

    private String cli(String... args) {
        var cmd=new ArrayList<String>();
        cmd.add("docker");
        cmd.addAll(List.of(args));
        return commands.run(cmd).strip();
    }

    public String daemon() {
        String id=cli("info","--format","{{.ID}}");
        if(id.isBlank()) throw new IllegalStateException("Docker 데몬 ID가 없습니다.");
        return id;
    }

    private void verify(Target target) {
        if(!daemon().equals(target.daemon())) throw new IllegalStateException("Docker 데몬이 변경되었습니다.");
    }

    public Target plan(String attempt,Launch launch,Lease lease) {
        validateRef(launch.imageRef());
        log.debug("[실행] 로컬 Docker 이미지 확인 | attemptId={} image={}/{}",attempt,root,launch.imageRef());
        String daemon=daemon();
        String image=cli("image","inspect","--format","{{.Id}}",root+"/"+launch.imageRef());
        if(!image.matches("sha256:[0-9a-f]{64}")) throw new IllegalStateException("로컬 이미지 ID 오류");
        return new Target(attempt,UUID.randomUUID().toString(),daemon,image,null,lease==null?null:lease.leaseId());
    }

    private String mount(Path path,String destination,boolean readonly) {
        if(path.toString().contains(",")) throw new IllegalArgumentException("마운트 경로에 쉼표를 사용할 수 없습니다.");
        var source=path.toAbsolutePath().normalize();
        return "type=bind,src="+source+",dst="+destination+(readonly?",readonly":"");
    }

    public String create(Target target, Launch launch, Path work, Lease lease) {
        verify(target);
        var cmd=new ArrayList<>(List.of("docker","create","--pull=never","--restart=no","--name",target.name(),
                "--label","image-ai.managed=true","--label","attempt_id="+target.attempt(),
                "--label","execution_group_id="+target.name(),"--workdir","/work",
                "--mount",mount(launch.pluginRoot(),"/plugin",true),
                "--mount",mount(work.resolveSibling(target.attempt()+"-runtime"),"/runtime",true),
                "--mount",mount(work,"/work",false)));
        artifacts.roots().forEach((key, path) -> cmd.addAll(List.of("--mount", mount(path, "/artifacts/" + key, true))));
        if("Linux".equalsIgnoreCase(System.getProperty("os.name"))) cmd.addAll(List.of("--user",identity));
        if(lease!=null) cmd.addAll(List.of("--label","lease_id="+lease.leaseId(),"--gpus","device="+lease.gpuUuid()));
        String entry=launch.pluginRoot().relativize(launch.entryPoint()).toString().replace('\\','/');
        cmd.addAll(List.of("--entrypoint",python,target.image(),"/runtime/plugin_supervisor.py","--entry","/plugin/"+entry,
                "--attempt-id",target.attempt(),"--group-id",target.name()));
        try { commands.run(cmd); }
        catch(IllegalStateException uncertain) { /* 응답 유실 시 이름으로 검증하며 재생성하지 않는다. */ }
        var created=inspect(target);
        if(!"created".equals(created.state())) throw new IllegalStateException("컨테이너 생성 확인 실패");
        log.debug("[실행] Docker 컨테이너 생성 완료 | attemptId={} name={} containerId={}",target.attempt(),target.name(),created.id());
        return created.id();
    }


    public List<String> managed() {
        return cli("ps","-a","--filter","label=image-ai.managed=true","--format","{{.Names}}")
                .lines().filter(n->n.matches("[0-9a-f-]{36}")).toList();
    }

    public Container inspect(Target t) {
        verify(t);
        String id=t.id()==null?t.name():t.id();
        String raw;
        try { raw=commands.runQuiet(List.of("docker","container","inspect","--format","{{json .}}",id)).strip(); }
        catch(IllegalStateException error) {
            if(!error.getMessage().contains("No such container: "+id)) throw error;
            // inspect 오류만으로 부재를 추정하지 않는다. 전체 ID와 이름 모두 대조한다.
            String inventory=cli("ps","-a","--no-trunc","--format","{{.ID}} {{.Names}}");
            verify(t);
            for(String row:inventory.lines().toList()) {
                if(!row.matches("[0-9a-f]{64} [^ ]+") || row.endsWith(" "+t.name()) || row.startsWith(id+" ")) throw error;
            }
            return new Container(null,"absent");
        }
        var data=json.readTree(raw);
        var labels=data.at("/Config/Labels");
        var full=data.path("Id").asString("");
        if(!full.matches("[0-9a-f]{64}") || (t.id()!=null&&!t.id().equals(full))
                || !("/"+t.name()).equals(data.path("Name").asString(""))
                || !t.image().equals(data.path("Image").asString(""))
                || !"true".equals(labels.path("image-ai.managed").asString(""))
                || !t.attempt().equals(labels.path("attempt_id").asString(""))
                || !t.name().equals(labels.path("execution_group_id").asString(""))
                || !Objects.equals(t.lease(),labels.path("lease_id").asString(null)))
            throw new IllegalStateException("컨테이너 식별 정보 불일치");
        return new Container(full,data.at("/State/Status").asString("unknown"));
    }

    public void start(Target t) {
        if(t.id()==null || !"created".equals(inspect(t).state())) throw new IllegalStateException("시작 불가");
        cli("start",t.id());
        log.debug("[실행] Docker 시작 명령 완료 | attemptId={} containerId={}",t.attempt(),t.id());
    }

    public void stop(Target t) {
        var c=inspect(t);
        switch(c.state()) {
            case "running","restarting" -> commands.run(List.of("docker","stop","--time",Long.toString(grace),c.id()),stopTimeout);
            case "paused" -> cli("kill",c.id());
            case "created" -> cli("rm",c.id());
        }
    }

    public void logFailure(Target t,Container c) {
        commands.logContainerErrors(c.id(),t.attempt());
    }

    public boolean remove(Target t,Container c) {
        verify(t);
        if("dead".equals(c.state())) cli("rm","-f",c.id());
        else if("created".equals(c.state()) || "exited".equals(c.state())) cli("rm",c.id());
        else return false;
        return "absent".equals(inspect(new Target(t.attempt(),t.name(),t.daemon(),t.image(),c.id(),t.lease())).state());
    }
}
