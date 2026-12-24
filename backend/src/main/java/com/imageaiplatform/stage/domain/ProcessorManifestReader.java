package com.imageaiplatform.stage.domain;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

@Component
public class ProcessorManifestReader {
    private final StageExecutionProperties settings;
    public ProcessorManifestReader(StageExecutionProperties settings){this.settings=settings;}

    public ProcessorManifest read(String codeRef) {
        var deployment=settings.deployments().stream().filter(d->d.codeRef().equals(codeRef)).findFirst()
                .orElseThrow(()->new IllegalArgumentException("서버에 등록된 배포물 codeRef를 지정해 주세요."));
        try {
            var root=deployment.directory().toRealPath();var path=root.resolve("manifest.yaml");
            require(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)&&Files.size(path)<=65536,"모듈 최상위에 64KiB 이하 manifest.yaml이 필요합니다.");
            var options=new LoaderOptions();options.setAllowDuplicateKeys(false);options.setCodePointLimit(65536);
            var manifest=map(new Yaml(new SafeConstructor(options)).load(Files.readString(path,StandardCharsets.UTF_8)));
            var id=text(manifest,"id",200,true);var family=text(manifest,"familyId",150,true);
            require(id.matches("[a-z][a-z0-9.-]*")&&family.matches("[a-z][a-z0-9.-]*"),"id와 familyId 형식을 확인해 주세요.");
            var type=text(manifest,"executionType",30,true);var contract=text(manifest,"contractVersion",30,true);
            require(type.equals("PYTHON_SCRIPT")&&contract.equals("2"),"현재는 PYTHON_SCRIPT 계약 2만 등록할 수 있습니다.");
            var entry=text(manifest,"entryPoint",500,true);var relative=Path.of(entry);var resolved=root.resolve(relative).normalize();
            require(!relative.isAbsolute()&&resolved.startsWith(root)&&Files.isRegularFile(resolved)&&resolved.toRealPath().startsWith(root),"entryPoint는 배포물 안의 실제 파일이어야 합니다.");
            var inputs=new ArrayList<ProcessorManifest.Input>();var outputs=new ArrayList<ProcessorManifest.Output>();
            var names=new HashSet<String>();
            for(var value:list(manifest,"inputs")){
                var input=map(value);var name=text(input,"name",100,true);
                require(names.add(name)&&input.get("required") instanceof Boolean,"입력 이름은 고유하고 required는 Boolean이어야 합니다.");
                inputs.add(new ProcessorManifest.Input(name,text(input,"description",2000,false),(Boolean)input.get("required"),optionalMap(input,"constraints")));
            }
            names.clear();for(var value:list(manifest,"outputs")){
                var output=map(value);var name=text(output,"name",100,true);require(name.matches("[a-zA-Z][a-zA-Z0-9_-]*")&&names.add(name),"출력 이름은 영문자로 시작하고 영숫자·밑줄·하이픈으로 구성하며 고유해야 합니다.");
                var constraints=new LinkedHashMap<>(optionalMap(output,"constraints"));
                require(output.get("required") instanceof Boolean,"출력 required는 Boolean이어야 합니다.");
                constraints.put("required",output.get("required"));
                for(var field:List.of("dataType","schemaName","schemaVersion"))if(output.containsKey(field))constraints.put(field,text(output,field,field.equals("schemaName")?200:100,true));
                for(var field:List.of("dataType","schemaName","schemaVersion"))if(constraints.containsKey(field))text(constraints,field,field.equals("schemaName")?200:100,true);
                require(constraints.containsKey("schemaName")==constraints.containsKey("schemaVersion"),"출력 스키마 이름과 버전을 함께 지정해 주세요.");
                outputs.add(new ProcessorManifest.Output(name,text(output,"description",2000,false),constraints));
            }
            require(!outputs.isEmpty(),"출력 포트가 하나 이상 필요합니다.");
            var parameters=optionalMap(manifest,"parameters");var defaults=optionalMap(parameters,"defaults");
            var gpuRequired=manifest.getOrDefault("gpuRequired",Boolean.FALSE);
            require(gpuRequired instanceof Boolean,"gpuRequired는 Boolean이어야 합니다.");
            return new ProcessorManifest(id,family,text(manifest,"name",200,true),text(manifest,"version",100,true),text(manifest,"description",2000,false),type,entry,contract,text(manifest,"runtimeRef",200,false),(Boolean)gpuRequired,List.copyOf(inputs),List.copyOf(outputs),defaults);
        }catch(IOException|YAMLException e){throw new IllegalArgumentException("manifest.yaml 또는 모듈 진입점을 읽을 수 없습니다.",e);}
    }
    private static List<?> list(Map<String,Object> map,String key){var value=map.get(key);require(value instanceof List<?>,key+"는 목록이어야 합니다.");return (List<?>)value;}
    private static Map<String,Object> optionalMap(Map<String,Object> map,String key){return map.containsKey(key)?map(map.get(key)):Map.of();}
    private static Map<String,Object> map(Object value){require(value instanceof Map<?,?>,"YAML 객체가 필요합니다.");var result=new LinkedHashMap<String,Object>();((Map<?,?>)value).forEach((k,v)->{require(k instanceof String,"YAML 키는 문자열이어야 합니다.");result.put((String)k,v);});return result;}
    private static String text(Map<String,Object> map,String key,int max,boolean required){var value=map.get(key);if(value==null&&!required)return null;require(value instanceof String&& !((String)value).isBlank()&&((String)value).length()<=max,key+" 문자열을 확인해 주세요.");return (String)value;}
    private static void require(boolean valid,String message){if(!valid)throw new IllegalArgumentException(message);}
}
