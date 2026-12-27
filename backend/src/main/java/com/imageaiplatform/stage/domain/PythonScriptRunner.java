package com.imageaiplatform.stage.domain;

import com.imageaiplatform.stage.domain.StageExecutionRows.PluginRow;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 운영자가 등록한 배포물만 고정된 JSON 파일 계약으로 실행합니다. */
@Component
public class PythonScriptRunner {
    public record Launch(String executable, Path entryPoint, String contractVersion, Path pluginRoot, String imageRef) {
        public Launch(String executable,Path entryPoint,String contractVersion) {
            this(executable,entryPoint,contractVersion,null,null);
        }
    }
    public record Result(String status, Integer exitCode, String stdout, String stderr,
                         String error, Map<String,List<String>> outputs) {}
    public record OutputFile(String path) {}
    public record ResultFile(Map<String,List<OutputFile>> outputs) {}
    private final StageExecutionProperties settings;
    private final JsonMapper json=JsonMapper.builder().build();
    public PythonScriptRunner(StageExecutionProperties settings){this.settings=settings;}

    public Launch resolve(PluginRow plugin) { return resolve(plugin,false); }

    public Launch resolve(PluginRow plugin,boolean docker) {
        if(plugin==null||!"PYTHON_SCRIPT".equals(plugin.executionType())||!"2".equals(plugin.contractVersion()))
            throw new IllegalArgumentException("지원하지 않는 프로세서 실행 계약입니다.");
        var deployment=settings.deployments().stream().filter(d->d.codeRef().equals(plugin.codeRef())).findFirst()
                .orElseThrow(()->new IllegalArgumentException("서버에 등록되지 않은 파이썬 배포물입니다."));
        var runtime=docker?null:settings.runtimes().stream().filter(r->r.runtimeRef().equals(plugin.runtimeRef())).findFirst()
                .orElseThrow(()->new IllegalArgumentException("서버에 등록되지 않은 실행 환경입니다."));
        try {
            var root=deployment.directory().toRealPath();
            var relative=Path.of(plugin.entryPoint());
            var entry=root.resolve(relative).normalize();
            if(relative.isAbsolute()||!entry.startsWith(root)||!entry.toRealPath().startsWith(root)||!Files.isRegularFile(entry))
                throw new IllegalArgumentException("배포물 진입점 경로가 올바르지 않습니다.");
            if(docker) {
                DockerClient.validateRef(plugin.runtimeRef());
                return new Launch(null,entry.toRealPath(),plugin.contractVersion(),root,plugin.runtimeRef());
            }
            return new Launch(runtime.executable(),entry.toRealPath(),plugin.contractVersion());
        } catch(IOException e){throw new IllegalArgumentException("파이썬 배포물 진입점을 찾을 수 없습니다.");}
    }

    public Result run(Launch launch,Path directory,Map<String,Object> request) {
        Process process=null;Thread stdoutThread=null,stderrThread=null;
        var stdout=new ByteArrayOutputStream();var stderr=new ByteArrayOutputStream();
        try {
            json.writeValue(directory.resolve("request.json").toFile(),request);
            var bootstrap=directory.resolve("plugin_runner.py");
            try(var resource=PythonScriptRunner.class.getResourceAsStream("/python/plugin_runner.py")) {
                if(resource==null)throw new IOException("공통 실행기 리소스가 없습니다.");
                Files.copy(resource,bootstrap,StandardCopyOption.REPLACE_EXISTING);
            }
            process=new ProcessBuilder(launch.executable(),bootstrap.toString(),"--entry",launch.entryPoint().toString(),"--request","request.json","--result","result.json")
                    .directory(directory.toFile()).start();
            process.getOutputStream().close();
            Process running=process;
            stdoutThread=Thread.ofPlatform().daemon().start(()->drain(running.getInputStream(),stdout));
            stderrThread=Thread.ofPlatform().daemon().start(()->drain(running.getErrorStream(),stderr));
            if(!process.waitFor(settings.timeout().toMillis(),TimeUnit.MILLISECONDS)) {
                terminate(process);join(stdoutThread);join(stderrThread);
                return failure("TIMED_OUT",null,stdout,stderr,"프로세서 실행 제한 시간을 초과했습니다.");
            }
            // Descendants must not keep writing outputs after the adopted process has exited.
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            join(stdoutThread);join(stderrThread);
            int exit=process.exitValue();
            if(exit!=0)return failure("FAILED",exit,stdout,stderr,"파이썬 실행 실패 ("+exit+"): "+stderr.toString(StandardCharsets.UTF_8).lines().findFirst().orElse("오류 내용 없음"));
            var file=directory.resolve("result.json");
            if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||!file.toRealPath().startsWith(directory)||Files.size(file)>1024*1024)
                return failure("FAILED",exit,stdout,stderr,"결과 JSON 파일을 확인할 수 없습니다.");
            var result=json.readValue(file.toFile(),ResultFile.class);
            if(result.outputs()==null)return failure("FAILED",exit,stdout,stderr,"결과에 outputs가 없습니다.");
            var outputs=new java.util.LinkedHashMap<String,List<String>>();
            result.outputs().forEach((port,files)->outputs.put(port,files.stream().map(OutputFile::path).toList()));
            return new Result("SUCCEEDED",exit,stdout.toString(StandardCharsets.UTF_8),stderr.toString(StandardCharsets.UTF_8),null,outputs);
        } catch(InterruptedException e){
            if(process!=null)terminate(process);Thread.currentThread().interrupt();
            return failure("FAILED",null,stdout,stderr,"실행이 중단됐습니다.");
        } catch(Exception e){return failure("FAILED",null,stdout,stderr,"파이썬 실행 또는 결과 계약을 확인해 주세요.");}
        finally {if(process!=null&&process.isAlive())terminate(process);}
    }
    private Result failure(String status,Integer exit,ByteArrayOutputStream out,ByteArrayOutputStream err,String message){return new Result(status,exit,out.toString(StandardCharsets.UTF_8),err.toString(StandardCharsets.UTF_8),message,Map.of());}
    private void drain(InputStream input,ByteArrayOutputStream output){
        try(input){byte[] buffer=new byte[8192];int n;while((n=input.read(buffer))!=-1){int keep=Math.min(n,Math.max(0,settings.maxLogBytes()-output.size()));if(keep>0)output.write(buffer,0,keep);}}
        catch(IOException ignored){ /* Process termination closes its pipes. */ }
    }
    private void join(Thread thread)throws InterruptedException{thread.join(2000);}
    private void terminate(Process process){process.descendants().forEach(ProcessHandle::destroyForcibly);process.destroyForcibly();try{process.waitFor(5,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}}
}
