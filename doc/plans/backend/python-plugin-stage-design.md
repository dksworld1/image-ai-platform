# 파이썬 플러그인 프로세서 설계

Java는 [시도 ID로 원 실행자와 공간을 조회](gpu-lease-design.md#복구-시-사용자-식별과-다음-스테이지-권한-확인)하고 권한을 재검사합니다. 요청 JSON에는 인증·권한 정보를 추가하지 않습니다. ADR-093 채택·미구현입니다.

## 플러그인 로그 처리

2026-12-23 [ADR-083](../../decisions/ADR-083-python-plugin-logging.md)과 [ADR-084](../../decisions/ADR-084-supervisor-log-rotation.md)에서 역할 분담과 세 설정 지원을 채택했습니다. Java 설정과 GPU 요청 파일 전달을 구현했습니다. Python 로그 수집·분할은 GPU-06에서 구현합니다.

### 설정과 전달

백엔드 `application.yaml`에서 CPU·GPU 공통 기본값을 관리합니다. 프로파일별 차이만 `application-{profile}.yaml`에서 재정의합니다.

```yaml
app:
  stage-execution:
    plugin-logging:
      level: INFO
      max-file-size-mib: 100
      max-total-size-mib: null
```

`StageExecutionProperties`에 `PluginLogging(String level, Long maxFileSizeMib, Long maxTotalSizeMib)`를 중첩합니다. `StageExecutionService`가 시도별 적용값을 검증하고 플러그인의 `parameters`와 분리해 요청을 구성합니다. `PythonScriptRunner`가 저장하는 `request.json`의 예시입니다.

```json
{
  "execution": {
    "logging": {
      "level": "INFO",
      "maxFileSizeMiB": 100,
      "maxTotalSizeMiB": null
    }
  }
}
```

실행 중에는 요청에 기록된 값을 유지합니다. Java는 JSON 키의 `MiB` 표기를 명시합니다. 기존 `max-log-bytes`는 stdout·stderr 각각의 DB 보관량에만 적용합니다.

- `level`은 DEBUG, INFO, WARNING, ERROR, CRITICAL 중 하나입니다.
- `maxFileSizeMiB`는 양의 정수입니다. 한 번에 받은 데이터가 남은 공간보다 크면 바이트 단위로 나눠 다음 파일에 이어 씁니다.
- `maxTotalSizeMiB`는 한 시도의 stdout·stderr·supervisor 파일을 합산합니다. 미지정 또는 null이면 용량에 따른 삭제 없이 분할만 합니다. 한도가 있으면 가장 오래된 닫힌 파일부터 삭제합니다. 열린 파일만 남으면 기록 중인 파일을 먼저 분할하고, 해당 파일이 비어 있으면 가장 큰 파일을 분할합니다. 분할 크기보다 작은 총한도는 거부합니다.

### 실행과 수집

1. Supervisor는 시도별 `logs/supervisor.000001.log`에 시도와 그룹 ID, PID, 스트림 수집 결과, 종료 코드와 자체 예외 Traceback을 기록합니다. Runner를 `python -X utf8 -u`로 시작하고 stdout과 stderr를 각각 `logs/stdout.000001.log`, `logs/stderr.000001.log`에 수집합니다.
2. 두 스트림을 동시에 고정 크기 바이트 블록으로 읽습니다. 분할과 전체 용량 계산은 두 스트림 간에 동기화합니다. 종료 시 남은 출력을 배출하고 파일을 닫은 뒤 [종료 기록 계약](gpu-lease-design.md#종료-기록과-기한-판정)에 따라 exit.json을 원자적으로 게시합니다.
3. Runner는 요청을 읽고 플러그인 import 전에 루트 로거를 한 번 초기화합니다. 잘못된 레벨은 실행 전에 오류로 알립니다. 지정 레벨 이상에서 `WARNING`까지는 stdout, `ERROR` 이상은 stderr로 한 번씩 출력합니다. 플러그인은 기본 설정을 상속하는 `logging.getLogger(__name__)`을 사용할 수 있습니다.
4. `print()`는 레벨과 무관하게 stdout에 기록합니다. `file=sys.stderr`를 지정하면 stderr에 기록합니다. 플러그인이 직접 구성한 별도 핸들러는 공통 설정과 다르게 동작할 수 있습니다.

5. Runner는 플러그인 로드, 실행, 출력 검증과 결과 저장을 INFO로 남깁니다. 예외 요약과 Traceback은 stderr로 보냅니다. Supervisor는 Runner 실패 시 stderr 끝 4 KiB에서 마지막 줄을 최대 1,500자로 잘라 `exit.json`의 오류에 포함합니다. Java는 종료 증거와 기한을 검증한 뒤 실패 사유를 보존합니다.
6. Supervisor 자체 예외는 외부 stderr에도 남깁니다. Windows 네이티브 실행은 시도 폴더의 `supervisor.stderr.log`를 사용합니다. 이 비상 파일은 분할 저장소 밖에 있습니다. Docker 실행은 실패 또는 시간 초과로 종료된 컨테이너를 삭제하기 전에 마지막 64줄 중 stderr를 최대 64 KiB까지 Java 앱 로그에 남깁니다.

### 로그 오류와 시간 초과

[ADR-085](../../decisions/ADR-085-plugin-log-failure-timeout.md)에 따라 로그 파일 생성·쓰기·분할·보존 정책 적용·flush·닫기 중 오류를 확인하면 Supervisor가 해당 시도를 실패로 판정합니다. 시작 전이면 Runner를 실행하지 않고 실행 중이면 해당 그룹에 종료를 요청합니다. 이미 생성된 `result.json`이 있어도 성공으로 게시하지 않습니다. 설정에 따른 정상적인 과거 로그 삭제는 허용합니다.

로그 쓰기나 수집 종료 대기가 멈추면 [Java 공통 실행 기한](gpu-lease-design.md#jvm-종료와-실행-시간-제한)을 적용합니다. Supervisor는 타임아웃을 판정하지 않습니다.

검증 시 디스크 쓰기 오류, Runner 정상 종료 후 로그 닫기 실패, 로그 쓰기 정지, Supervisor 정지, JVM 강제 종료와 Java 실행기와 스케줄러의 동시 시간 초과 처리을 구분합니다.

## 결과 JSON 원자적 저장 — 2026-12-22

공통 실행기는 `result.json`과 같은 디렉터리의 임시 파일에 UTF-8 JSON을 기록하고 파일을 닫은 뒤 `os.replace`로 교체합니다. 기록 또는 교체 실패 시 임시 파일을 정리합니다. 파일이 보이면 완성된 JSON이며, 아티팩트 등록과 실행 상태 확정은 Java가 이어서 처리합니다.

- 종류: 설계 제안
- 승인 상태: 2026-12-01 사용자 지시로 첫 실행 엔진 구현 승인
- 구현 상태: 한 서버 내 제한 병렬 스테이지 실행과 파이썬 공통 실행 계약 2 구현. 분산·자동 재시도 등 후속
- 작성일: 2026-11-22
- 갱신일: 2026-12-04
- 명칭 결정: 개별 플러그인 실행 단위는 프로세서이며, 프로세서 흐름은 스테이지, 스테이지 흐름은 파이프라인입니다. 명칭·계층을 확정했고 2026-12-01 첫 실행 엔진을 구현했습니다.
- 스키마 연결: processor · processor_version · processor_input · processor_output. [3계층 정의 저장 모델](pipeline-flow-persistence-design.md)을 따릅니다.
- 관련 문서: [실행 파이프라인 데이터 모델링](../execution-pipeline-data-modeling.md), [플러그인 처리 단계](stage-08-plugin-processing.md), [ADR-049](../../decisions/ADR-049-artifact-file-unification.md), [ADR-051](../../decisions/ADR-051-in-process-artifact-lifecycle.md)

## 문제와 목표

데이터셋과 앞 단계 산출물을 파이썬 코드에 전달하고, 학습 모델이나 평가 결과 등 여러 산출물을 한 번의 실행에서 만들어 다음 프로세서에 연결합니다. 모델 한 건은 가중치·설정·토크나이저 등을 함께 보관하는 아티팩트 한 건으로 표현합니다.

## 범위와 제외 범위

1차 개발 범위는 파이썬 스크립트 실행, 입력 파일 준비, 결과 수집과 아티팩트 확정입니다. 모델 레지스트리, 모델 배포, 다른 실행 유형, 사용자 임의 코드 업로드 및 분산 워커는 후속 범위입니다.

## 제안 설계

### 프로세서 타입과 버전

프로세서 버전 생성 시 실행 타입을 지정합니다. 1차 지원 값은 `PYTHON_SCRIPT`입니다. 전처리·학습·평가 프로세서가 같은 실행 타입을 사용하고 각 버전의 스크립트와 포트로 처리 목적을 표현합니다.

프로세서 버전에는 실행 타입, 스크립트 배포물의 고정 식별값, 상대 진입점, 파이썬 실행 환경 식별값, 입출력 계약 버전, 포트 선언 및 매개변수 기본값을 기록합니다. 실행 환경에는 파이썬과 의존성 버전이 포함됩니다. 공개된 버전은 고정하며 변경 시 새 버전을 발행합니다. 스테이지 내부 프로세서 노드는 실행할 프로세서 버전을 명시적으로 참조합니다.

### 입력과 출력

| 실행 요청에 바인딩하는 입력 | 실행에 전달하는 값 |
|---|---|
| 데이터셋 | 현재 구현은 datasetId + versionId로 고정 버전을 선택하고 실행 접수 시 새 입력 아티팩트에 복사합니다. [현재 버전 정의](../../db-schema/tables/dataset/dataset-version.md). 불변 데이터셋·상속 모델은 후속 제안입니다. |
| 기존 아티팩트 | 같은 공간에서 실행 요청자가 읽을 수 있는 `AVAILABLE` 아티팩트 ID를 고정합니다. |
| 내부 학습 모델 | 앞 단계의 성공 시도에서 확정한 모델 아티팩트 ID를 연결하거나 이전에 확정된 모델 아티팩트를 선택합니다. |

현재 데이터셋 입력은 실행 접수 때 지정 버전의 고정 파일 목록을 새 아티팩트에 복사합니다. 실행 중에는 이 아티팩트 ID를 유지합니다. 불변 데이터셋 저장 시 매니페스트 생성·부모 상속 해석과 재시도 입력 재사용 자동화는 후속 설계입니다.

기존 파이프라인 설계대로 이름 있는 포트 하나에 아티팩트 하나를 연결합니다. 서로 독립적인 여러 결과는 출력 포트를 여럿 선언해 전달합니다. 예를 들어 학습 프로세서의 `trained_model` 포트는 모델 아티팩트를, `metrics` 포트는 평가 지표 아티팩트를 제공합니다. 모델 아티팩트 하나에는 여러 파일을 포함할 수 있습니다. 모든 출력 포트 키를 요구하며 required=true 출력에는 파일을 하나 이상 요구합니다. 선택 출력은 빈 목록을 허용합니다. 선택 입력은 생략할 수 있으며 필수 입력, 포트별 데이터 종류, 선언된 스키마를 실행 전에 확인합니다.

### 파이썬 실행 계약

1. 백엔드는 시도별 작업 디렉터리를 만들고, 확정 입력 파일을 읽기 전용으로 제공하고 출력 디렉터리를 준비합니다.
2. 백엔드는 DB 실행환경의 파이썬으로 공통 실행기를 자식 프로세스에서 실행합니다. 인자로 `--entry <플러그인 경로>`, `--request <경로>`, `--result <경로>`를 전달합니다. 요청 파일은 UTF-8 JSON이며 `contractVersion`, `parameters`, 포트 이름별 `inputs`와 `outputs`를 담습니다. 각 입력에는 아티팩트 ID, 데이터 종류, 작업 디렉터리 기준 상대 파일 경로를 담고, 각 출력에는 상대 출력 디렉터리를 담습니다. 값이 없는 선택 입력은 생략합니다.
3. 공통 실행기는 요청 입력 바인딩을 포트별 파일 목록으로 매핑해 플러그인의 run(inputs, parameters=..., work_directory=...)을 호출합니다. 플러그인은 파일을 작성하고 출력 포트별 파일 정보 딕셔너리 목록을 반환합니다. 공통 실행기가 검증 후 UTF-8 결과 JSON을 저장합니다. 정상 완료 시 종료 코드 `0`을 반환합니다. 표준 출력과 표준 오류는 시도별 로그로 수집합니다.
4. 백엔드는 종료 코드, 결과 JSON, 포트 일치 여부, 상대 경로 범위, 파일 존재 및 선언된 제약을 확인합니다. 데이터 종류는 포트 선언을 기준으로 등록하고 실제 형식과 스키마는 처리 계약에 따라 검증합니다. 백엔드 프로세스의 `ArtifactService`가 파일을 등록하고 확정합니다.
5. 모든 출력이 확정된 뒤 출력 바인딩과 채택 시도를 함께 기록해 후속 노드에서 조회할 수 있게 합니다. 스크립트 실패, 시간 초과, 취소, 계약 위반 또는 일부 등록 실패 시 해당 시도의 출력을 전달하지 않고 오류 원인을 기록합니다. 시도의 미채택 산출물은 아티팩트 생명주기에 따라 정리합니다. 재시도는 같은 입력과 프로세서 버전을 사용하고 작업 경로를 새로 만듭니다.

## 대안과 장단점

- 자식 프로세스와 JSON 파일 계약은 기존 백엔드의 아티팩트 생명주기를 재사용할 수 있고 계약을 독립적으로 검증하기 쉽습니다. 입력 파일 준비와 자식 프로세스 종료 처리가 필요합니다.
- 원격 파이썬 워커는 실행 자원을 독립적으로 운영할 수 있습니다. 작업 전달, 파일 전송, 결과 채택을 위한 프로세스 간 계약이 필요하므로 1차는 로컬 자식 프로세스로 시작합니다.

## 보안·운영

1차는 운영자가 등록한 버전 고정 스크립트만 실행합니다. 백엔드가 실행 요청자의 기능 권한과 공간 멤버십을 검사하고 스크립트에는 작업에 필요한 파일과 매개변수만 전달합니다. 스크립트에는 DB 접속 정보나 서비스 자격 증명을 전달하지 않습니다. 자식 프로세스 경계만으로 파일·네트워크 접근이 격리되지는 않습니다. 사용자 제공 코드를 지원하기 전에 별도 격리 방식을 결정합니다.

현재 실행 시도별 시간 한도를 적용하며 시간 초과 시 실행 프로세스와 확인 가능한 자식 프로세스를 종료합니다. 로그는 크기를 제한해 시도 ID로 실행 상세에서 조회합니다. 취소 API와 추가 자원 격리는 후속입니다.

## 구현 및 검증 계획

1. 프로세서 버전에 `PYTHON_SCRIPT`와 진입점, 실행 환경, 계약 버전을 등록하고 해당 버전을 실행에 고정합니다.
2. 데이터셋 스냅샷과 기존 모델 아티팩트를 각각 입력받아 새 모델과 지표를 생성한 뒤, 후속 프로세서가 새 모델을 읽는 흐름을 검증합니다.
3. 필수 입력 누락, 잘못된 결과 경로, 시간 초과와 일부 출력 등록 실패에서 후속 전달이 차단되는지 검증합니다. 재시도 시 입력 ID가 유지되고 새 시도의 성공 결과만 연결되는지 확인합니다.

## 결정 및 결과

초기 제안을 바탕으로 2026-12-01 동기·순차 스테이지 실행을 승인·구현했습니다. 현재 계약과 후속 범위는 아래 구현 결과와 ADR-059를 따릅니다.

## 실행 엔진 구현 — 2026-12-01

사용자 지시로 첫 스테이지 실행 엔진을 구현했습니다. [ADR-059](../../decisions/ADR-059-stage-execution-engine.md), [테이블 정의](../../db-schema/tables/stage/README.md#실행-테이블--v35), [실행 API](../../api/api.md#스테이지-실행--2026-12-01)를 따릅니다.

### 실행 범위와 상태

- 공개 stage_version만 실행합니다. 고정 processor_version과 위상 순서를 사용하고 독립 노드도 순차 실행합니다. 현재 HTTP 요청 안에서 완료되며 요청자의 인증 정보를 그대로 사용합니다. 실행 시도는 프로세서마다 1회입니다.
- 입력은 이름별 `artifactId` 또는 `datasetId + versionId`입니다. 같은 공간·AVAILABLE 상태를 검사합니다. 데이터셋 버전은 현재 고정 파일 목록을 새 아티팩트에 복사해 AVAILABLE로 확정하고 원본 버전도 stage_run_input에 남깁니다. 파일 내부 이름에 images/ 또는 files/를 붙여 종류 간 이름 충돌을 피합니다.
- 스테이지 상태는 RUNNING → SUCCEEDED/FAILED, 프로세서 상태는 WAITING → RUNNING → SUCCEEDED/FAILED이며 실패 이후 노드는 SKIPPED입니다. 실행 시도는 RUNNING → SUCCEEDED/FAILED/TIMED_OUT입니다.
- 매개변수는 프로세서 기본값에 노드별 값을 덮어써 실제 합성 JSON을 processor_run에 고정합니다. 임의 런타임 경로나 스크립트는 요청받지 않습니다.
- 실행 진입은 stage:execution:run 및 stage:definition:read가 필요합니다. 기존 ArtifactService를 호출하므로 pipeline:artifact:read/create/update도 필요합니다. 데이터셋 입력이면 dataset:version:read도 검사합니다. 모든 대상은 활성 공간 멤버십을 요구합니다. 실행은 생성자 전용이 아니며 권한 있는 같은 공간의 활성 멤버가 할 수 있습니다.
- stage:execution:read와 활성 공간 멤버십으로 실행 목록·상세·제한된 로그를 조회합니다. 실행 시작 응답은 요청자가 만든 실행의 전체 결과입니다.

### 파이썬 공통 실행 계약 2

DB `processor_version.contract_version`은 문자열 `"2"`입니다. 계약 1의 직접 실행 방식은 지원하지 않습니다. Java는 JAR의 `/python/plugin_runner.py` 리소스를 시도 작업 디렉터리에 복사하고 다음처럼 실행합니다. 플러그인 코드는 등록된 배포 폴더에서 import하며 작업 디렉터리에 복사하지 않습니다.

```text
<DB runtime_ref에 연결된 python> plugin_runner.py --entry <배포 폴더의 진입점> --request request.json --result result.json
```

요청 파일 예시입니다. `ports`는 등록된 DB 입력 포트·출력 constraints_json에서 구성합니다. 실행 시 매니페스트를 다시 읽지 않습니다.

```json
{
  "contractVersion": "2",
  "parameters": {"angle": 90},
  "ports": {
    "inputs": [{"name": "images", "required": true}],
    "outputs": [{"name": "rotated", "required": true}]
  },
  "inputs": {
    "images": {
      "artifactId": "fixed-id", "dataType": "images",
      "files": [{"path": "inputs/0/file-id", "internalName": "a.png", "mediaType": "image/png", "sizeBytes": 100, "checksum": "sha256"}]
    }
  },
  "outputs": {"rotated": "outputs/rotated"}
}
```

공통 실행기는 첫 번째 위치 인자로 입력 포트 이름→파일 정보 목록 딕셔너리를 전달합니다. 선택 포트가 연결되지 않으면 `[]`입니다. 매개변수와 작업 디렉터리는 키워드 인자입니다. 플러그인은 JSON을 읽거나 쓰지 않습니다.

```python
def run(inputs: dict, parameters: dict, work_directory: str) -> dict:
    images = inputs["images"]
    # 입력 item의 path는 work_directory 기준 상대 경로입니다.
    # 출력 파일은 outputs/<출력 포트 이름>/ 아래에 생성합니다.
    return {"rotated": [{"path": "outputs/rotated/0-rotated.png"}]}
```

결과 파일은 공통 실행기가 아래 형태로 저장합니다.

```json
{"outputs": {"rotated": [{"path": "outputs/rotated/0-rotated.png"}]}}
```

- 반환값은 딕셔너리이며 선언된 출력 포트와 키가 정확히 같아야 합니다. 선택 출력도 키가 필요합니다. 각 값은 리스트이며 null은 거부합니다.
- 출력 required=true는 최소 파일 1개, false는 빈 리스트 허용입니다. 값은 매니페스트에서 등록 시 constraints_json.required에 보존합니다. 기존 DB 포트에 해당 값이 없으면 true로 취급합니다.
- 각 파일은 path 문자열을 가진 딕셔너리입니다. 해당 출력 폴더 내부 실제 파일만 허용하며 절대 경로·범위 이탈·심볼릭 링크·중복 파일을 거부합니다. Java도 결과를 다시 검증합니다. 결과 JSON은 1MiB 이하입니다.
- 필수 입력 누락, 플러그인 예외, 반환 계약 위반은 비정상 종료로 처리하고 포트명·이유를 stderr와 시도 오류에 기록합니다. 성공 결과를 게시하지 않습니다.
- 빈 선택 출력은 아티팩트를 만들지 않으며 시도·스테이지 출력 행도 만들지 않습니다. 연결된 다음 입력에는 바인딩이 없는 것으로 전달합니다. 다음 입력이 필수이면 실패하고 선택이면 빈 목록입니다. 기존 아티팩트의 최소 파일 1개 규칙을 유지합니다.
- 출력 constraints_json의 dataType·schemaName·schemaVersion을 아티팩트에 반영합니다. 파일 mediaType은 기존과 같이 application/octet-stream이며 개별 반환 파일의 추가 메타데이터는 DB에 반영하지 않습니다.
- 전체 검증 후 아티팩트 생성·파일 등록·확정과 시도 성공을 하나의 트랜잭션으로 커밋합니다. 등록 실패 시 해당 시도의 출력을 롤백합니다.
- [출력 아티팩트 저장 설계](gpu-lease-design.md#출력-아티팩트-저장-위치)는 미보호 출력의 원본 경로를 등록하고 보호 출력만 별도 복사합니다. 아직 미구현이며 후속 플러그인 입력 준비 절차는 유지합니다.
- 입력은 스토리지에서 복사하고 크기·SHA-256 검사 후 읽기 전용으로 표시합니다. DB 접속 정보·JWT는 전달하지 않습니다. 같은 OS 사용자로 실행하는 코드에 대한 샌드박스는 아닙니다.
- 기존 시간 제한·자식 프로세스 종료·stdout/stderr 제한 수집·병렬 조정자를 유지합니다.

### 설정과 한계

application.yaml의 app.stage-execution에 work-directory, timeout(기본 PT5M), max-log-bytes(기본 65536), plugin-root(기본 ./plugins), runtimes(runtime-ref·executable)를 둡니다. 기본 네이티브 런타임 목록은 비어 있습니다. 운영자는 루트 아래 버전 고정 폴더를 준비하며 사용 중인 공개 배포물을 덮어쓰지 않습니다. 기동 전수 검사기는 추가하지 않았고 실제 실행 요청에서 배포물을 해석합니다.

local 프로필의 네이티브 런타임 `local-python`은 Windows의 Anaconda `img-ai-py311` 환경을 사용합니다. [실행 파일 설정과 테스트 절차](../../operations/deployment.md)를 따릅니다. local seed가 두 공통 공간에 이미지 회전과 분류 학습·추론·평가 샘플을 등록합니다. Pillow는 해당 Python 환경에 사전 설치해야 합니다. 기존 파일 복사 코드·매핑은 제거하고 기존 DB의 복사 예시는 참조 보존을 위해 DRAFT로 전환합니다. 기존 목업 크기 변경·학습·평가에는 실행 배포물을 연결하지 않았습니다. 설치 경로가 다르면 서버 외부 YAML에서 실제 파이썬 실행 파일을 지정합니다.

현재는 상위 파이프라인 실행, 작업 큐·분산 워커, 자동 재시도, 취소 API, 실행 UI, JVM 강제 종료 후 복구 점검, 작업 디렉터리 자동 정리를 구현하지 않습니다. 작업 폴더에는 입력 복사본이 남으므로 운영에서 보관·정리 정책을 별도로 정해야 합니다. 재시도하려면 새 스테이지 실행을 요청하며 서버 장애 후 이전 RUNNING 기록을 자동 복구하지 않습니다. 계정 활성·DB 권한은 보호된 서비스 호출에서 확인합니다. JWT 만료는 HTTP 진입 필터에서 판정하며 실행 중 토큰 만료로 작업을 즉시 취소하지는 않습니다. 강한 권한 회수 동시성은 기존 미완료 과제입니다.

### 검증

- Java 21에서 StageExecutionTest 8개, StageTest 5개, PipelineTest 6개, ArtifactTest 5개 총 24개 통과.
- 실제 Python 자식 프로세스 2단 연쇄 실행·합성 매개변수·입출력 고정·로그 제한, 스크립트 실패·후속 건너뛰기, 시간 초과, 심볼릭 링크·결과 누락, 출력 등록 실패 롤백, 최종 출력 확정 실패의 부분 노출 차단, 권한·공개·배포물 검사, 데이터셋 고정 버전 입력을 검증했습니다.
- local V35 적용 및 백엔드 기동 후 health UP. 실제 API에서 데이터셋 생성·파일 업로드·버전 확정·공개 복사 스테이지 준비·실행·기록 조회를 수행해 SUCCEEDED와 결과 아티팩트 1개, 종료 코드 0을 확인했습니다. 확인용 데이터는 local에만 생성했고 운영 DB는 변경하지 않았습니다.

## 서버 내 병렬 조정자 — 2026-12-02

사용자 지시로 「스테이지 전체는 할당된 서버 한 대에서 실행」을 고정하고 내부 프로세서 병렬 실행을 추가했습니다. [ADR-060](../../decisions/ADR-060-local-stage-parallel-coordinator.md)이 앞선 순차 실행 방침을 확장합니다. 이 문서의 2026-12-01 순차 구현 설명은 당시 이력입니다.

- StageExecutionCoordinator가 공개 그래프의 직접 선행 노드 수와 후속 노드 집합을 계산하고, 선행 조건이 없는 노드를 실행 가능 큐에 넣습니다. 한 선행 노드가 여러 입력 포트를 공급해도 선행 완료는 노드 기준으로 한 번만 셉니다.
- 각 프로세서는 자기 입력·작업 폴더·DB 트랜잭션·아티팩트를 독립적으로 처리합니다. 출력 아티팩트·성공 시도가 커밋된 후에만 완료 결과를 조정자에게 반환합니다.
- 조정자는 완료 큐에서 기다리고 직접 선행 노드의 성공을 모두 확인한 후 다음 노드를 제출합니다. A→B→E→D와 A→C→F→D에서는 E·F 완료를 모두 기다려 D를 제출합니다. 전체 분기의 완료를 미리 하나의 카운터로 추정하거나 DB를 계속 조회하지 않습니다.
- 공유 결과 맵은 조정자 스레드만 갱신합니다. 작업에는 확정 결과의 Map.copyOf 스냅샷을 전달하며 작업이 결과 맵을 동시 변경하지 않습니다.
- application.yaml의 app.stage-execution.max-parallel-processors는 서버/JVM 전체 공유 풀의 최대 작업 수이며 기본값은 2입니다. 한 실행도 최대 그 수만큼만 제출합니다. 1로 바꾸면 순차 실행하며 변경 적용에는 서버 재기동이 필요합니다. 작업 준비·Python 실행·출력 저장까지 슬롯에 포함되고 큐 대기 시간은 Python timeout에 포함되지 않습니다.
- 첫 실패 관찰 이후 새 노드를 제출하지 않습니다. 이미 제출한 형제 작업은 완료 또는 기존 프로세서 시간 초과까지 기다리고, 이후 미제출 WAITING 노드를 SKIPPED로 바꾼 뒤 스테이지 FAILED를 확정합니다. 작업을 강제로 취소하는 기능은 추가하지 않습니다.
- DelegatingSecurityContextCallable이 작업별 인증 컨텍스트를 설정하고 finally에서 풀의 이전 컨텍스트를 복원합니다. 요청자 user_key와 권한 검사·감사 기록이 유지됩니다. 스레드 사이에 DB 트랜잭션을 공유하지 않습니다.
- HTTP 완료 응답, 스테이지 한 서버 실행, API·DB 스키마·파이썬 계약은 유지합니다. 분산 워커·임대·선출·메시지 큐·재시작 복구는 도입하지 않았습니다.
- 검증: StageExecutionCoordinatorTest 3개 + StageExecutionTest 9개, 총 12개 통과. 깊이가 있는 분기·합류, 동시 실행 수 1/2, 실패 후 형제 대기·합류 차단, 인증 분리, 실제 Python의 B/C 동시 시작 장벽과 D가 E/F 커밋 뒤 시작하는 것을 확인했습니다. 기존 실행·시간 초과·출력 롤백·데이터셋 입력 검증도 통과했습니다.

## 개발 예정 항목

### 독립 스테이지 비동기 접수

[ADR-108](../../decisions/ADR-108-async-stage-api.md) 채택·미구현. 현재 동기 API는 구현 시점에 다음 계약으로 변경합니다.

- [ADR-110](../../decisions/ADR-110-input-preparation-and-access.md)에 따라 POST 접수 전에 `stage:execution:run`과 `stage:execution:read`를 모두 검사합니다. 하나라도 없으면 403으로 거부하고 실행 기록과 큐 작업을 만들지 않습니다. 기존 공간·정의·아티팩트 권한 검사도 유지합니다. GET은 조회 시점의 조회 권한과 공간 멤버십을 재검사하며 실행 권한을 추가로 요구하지 않습니다. [ADR-111](../../decisions/ADR-111-processor-access.md)에 따라 접수 후에도 각 프로세서 실행 직전 최초 요청자의 실행·조회 및 관련 필수 권한을 현재 DB에서 재검사합니다.
- `POST /api/stages/{stageId}/versions/{versionId}/runs`는 권한·요청 검증 후 실행 ID와 복구 가능한 접수 정보를 커밋하고 `202 Accepted`, 본문 `{"runId":"..."}`, `Location: /api/stages/runs/{runId}`를 반환합니다. 접수 실패 시 성공 응답을 보내지 않습니다. GPU 대기, Python 실행, 결과 확정을 기다리지 않습니다.
- 호출자는 기존 `GET /api/stages/runs/{runId}`에서 진행 상태와 최종 결과를 조회합니다. 기존 조회 권한과 공간 검사를 유지합니다. 접수 후 JVM 큐 제출이 누락돼도 DB의 기존 실행 ID로 재개합니다.
- 서버와 호출부·타입·API 문서를 함께 변경합니다. 접수 전에 아래 입력 계약을 검증합니다.

### 스테이지 외부 입력 계약

[ADR-109](../../decisions/ADR-109-stage-artifact-inputs.md) 채택·미구현. 독립 실행 POST와 내부 스테이지 호출 모두 지정한 외부 포트별로 완성된 아티팩트 ID 하나만 전달합니다.

```json
{
  "inputs": {
    "images": { "artifactId": "A001" },
    "labels": { "artifactId": "A002" }
  }
}
```

- 스테이지 요청에서 datasetId, versionId, labelVersionId, kind 및 파일 경로를 허용하지 않습니다. artifactId와 함께 전달해도 거부합니다. 선택 포트는 생략할 수 있습니다. 알 수 없는 포트, 필수 입력 누락, 빈 ID, WRITING·FAILED 입력은 거부합니다. 같은 공간·현재 읽기 권한·AVAILABLE 여부와 포트 계약을 검증합니다.
- 학습·추론의 업무 요청은 기존처럼 데이터셋과 라벨 버전을 선택할 수 있습니다. 업무 서비스가 고정 버전과 접수 당시 라벨 스냅샷을 사용해 입력을 준비하고 기존 AVAILABLE 아티팩트는 그대로 재사용합니다. 원본 버전과 공급 범위는 업무 이력에 보존합니다. 후속 스테이지는 이전 stage_run_output의 확정 ID를 사용합니다.
- 모든 입력이 준비되면 stage_run과 stage_run_input을 같은 트랜잭션에서 생성합니다. stage_run_input.artifact_id는 필수이며 신규 연결의 dataset_id와 dataset_version_id는 모두 NULL입니다. 기존 이력은 유지합니다. 실행 엔진은 데이터셋을 조회하거나 입력 아티팩트를 새로 만들지 않습니다.
- 내부 프로세서의 출력은 실행 중 포트별로 동적 생성합니다. 선행 성공 후 processor_attempt_output의 확정 ID를 연결하고 실제 시도 입력은 processor_attempt_input에 보존합니다. 실행 시 inputs 폴더로 복사하는 기존 방식과 Python 요청 파일 계약은 유지합니다.
- 검증 시 버전 직접 입력과 미완성 입력은 실행 행 생성 전에 거부하고 정상 접수·재기동·후속 실행에서 같은 ID를 유지하는지 확인합니다.

### 데이터셋 구성별 입력 포트 공급 — 2026-12-04

ADR-109에 따라 아래 구성 선택과 변환은 스테이지 호출 전 업무 서비스가 담당합니다. 스테이지에는 구성별로 준비된 아티팩트 ID만 전달합니다.

- [ ] 데이터셋의 고정 버전에서 이미지 또는 데이터 파일을 선택하여 서로 다른 입력 포트에 공급하는 기능.
- 등록 근거: 사용자 요청. 상태: 개발 예정·미구현. 이번 작업은 예정 항목 기록만 수행합니다.
- 현재는 버전의 이미지·데이터 파일 전체를 아티팩트 하나로 묶어 포트 하나에 공급합니다. 예정 기능은 입력 바인딩에서 공급할 구성 범위를 선택하고, 선택한 파일들로 입력 아티팩트를 각각 준비합니다.
- 사용 예: 같은 데이터셋 v5의 이미지 목록은 `images` 포트에, 데이터 파일 목록은 `labels` 포트에 공급합니다. `labels`는 예시 포트 이름이며 데이터 파일 내용을 자동으로 라벨이라고 판정하는 의미는 아닙니다.
- 포트 하나에 아티팩트 하나를 전달하는 원칙과 고정 버전 참조를 유지합니다. 기존 전체 구성 입력 방식도 유지합니다.
- 구현 시 입력 바인딩 API·화면, 구성별 아티팩트 준비, 실행 기록에서 선택 범위 추적을 함께 반영합니다. 상세 필드·스키마는 구현 설계에서 정합니다.
- 완료 기준: 같은 고정 버전의 이미지·데이터 파일을 서로 다른 포트에 공급할 수 있고, 각 입력 아티팩트에는 선택한 구성만 포함되며 실행 기록으로 원본 버전과 공급 범위를 확인할 수 있습니다.

## 모듈 매니페스트 등록 — 2026-12-04

2026-12-24부터 최상위 `gpuRequired`는 선택 Boolean입니다. 생략 시 `false`이며 명시한 null이나 문자열은 거부합니다. 등록 시 버전별로 DB에 고정합니다. [ADR-139](../../decisions/ADR-139-processor-device-policy.md)에 따라 CPU 전용 실행을 제외하고 `true`인 버전만 GPU를 임대합니다. 서버는 플러그인 매개변수를 장치에 맞춰 바꾸지 않습니다.

사용자 지시로 다음 형식을 최종 적용했습니다. [ADR-061](../../decisions/ADR-061-processor-module-manifest.md), [등록 API](../../api/api.md#프로세서-매니페스트-등록--2026-12-04)를 따릅니다.

```text
image-rotate-v1/
  manifest.yaml
  processor.py
  requirements.txt
```

```yaml
id: image.rotate.v1
familyId: image.rotate
name: 이미지 회전
version: "1.0.0"
description: 입력 이미지를 지정한 각도만큼 반시계 방향으로 회전합니다.
executionType: PYTHON_SCRIPT
entryPoint: processor.py
contractVersion: "2"
inputs:
  - name: images
    description: 회전할 이미지 파일 목록
    required: true
outputs:
  - name: rotated
    description: 회전된 PNG 이미지 파일 목록
    required: true
    dataType: images
parameters:
  defaults:
    angle: 90
```

실제 샘플은 `backend/plugins/local/image-rotate-v1/` 한 종류입니다. Pillow로 반시계 회전하고 크기를 확장해 PNG로 저장합니다. angle 기본값은 90입니다.

| 필드 | 의미·규칙 |
|---|---|
| id | 특정 배포 버전의 모듈 ID, 필수 200자 이하. 다른 버전은 새 ID |
| familyId | 같은 기능 계열, 필수 150자 이하 |
| name | 계열 표시 이름, 필수 200자 이하 |
| version | 배포 버전 문자열, 필수 100자 이하. YAML에서 문자열로 작성. SemVer 표기는 예시이며 형식 전체를 강제하지 않음 |
| description | 선택 설명, 2000자 이하 |
| executionType | 현재 PYTHON_SCRIPT |
| entryPoint | 배포 폴더 내부의 실제 상대 파일, 500자 이하 |
| contractVersion | 현재 문자열 "2" |
| runtimeRef | 선택적 참고값. DB에 저장할 실행 환경 선택에 사용하지 않음 |
| inputs | 이름·required(Boolean)·선택 설명/constraints. 입력이 없으면 빈 목록 |
| outputs | 하나 이상의 출력 이름·required(Boolean)·설명·dataType/schemaName/schemaVersion·constraints. 이름은 영문자 시작, 영숫자·밑줄·하이픈 |
| parameters.defaults | 선택 JSON 객체. 생략하면 빈 객체 |

id·familyId는 소문자 영문으로 시작하고 소문자 영문·숫자·점·하이픈을 사용합니다. 포트 이름은 방향별로 고유해야 합니다. 출력 스키마 이름·버전은 함께 지정합니다. 파일은 UTF-8 YAML, 최상위 manifest.yaml이며 64KiB 이하입니다. 중복 YAML 키와 잘못된 필드 형식은 등록 요청에서 거부합니다.

### 등록과 실행 환경 우선순위

1. 운영자가 app.stage-execution.plugin-root 아래 배포 폴더를 준비하고 상대경로를 codeRef로 등록합니다.
2. 활성 공간 운영자가 등록 API에 workspaceId·codeRef·runtimeRef를 보냅니다.
3. 매니페스트의 계열·버전·포트·기본값을 DB에 원자적으로 등록합니다. 같은 공간의 familyId는 같은 processor_id를 사용하고 버전별 processor_version_id는 새 UUID입니다.
4. version 문자열은 processor_version.module_version, id는 module_id에 보관합니다. 내부 version_no는 별도 증가 정수입니다. 동일 모듈을 다른 공간에도 등록할 수 있습니다.
5. runtimeRef는 반드시 등록 요청에서 선택해 DB runtime_ref에 저장합니다. 매니페스트에 같은 이름의 값이 있어도 사용하지 않습니다. 잘못된 DB 환경 선택을 매니페스트로 대체하지 않습니다.
6. 실행 시 매니페스트를 다시 읽거나 DB를 갱신하지 않습니다. DB의 execution_type·entry_point·runtime_ref·contract_version·포트·매개변수를 사용하며 실제 실행 파일 경로는 서버 YAML에서 해석합니다.

공개 버전 덮어쓰기·기동 자동 등록·자동 스캔은 없습니다. 등록 UI는 추가하지 않았으며 명시적 API를 제공합니다. Java 내장 프로세서와 전처리 라이브러리 탑재는 이번 구현 범위에 포함하지 않았습니다.

### 구현·검증

- ProcessorManifestReader → ProcessorManifestService → ProcessorManifestDao/MyBatis가 기존 SnakeYAML 의존성을 사용해 등록합니다. 추가 패키지 의존성은 없습니다.
- V36은 family_id·module_id·module_version을 추가합니다. 기존 UUID와 실행 참조는 보존하며 식별자가 없는 기존 데이터는 NULL로 유지합니다. local 복사 예시 두 버전에만 식별자를 연결하고 기존 실행 환경은 변경하지 않습니다.
- ProcessorManifestTest 4개 + StageExecutionTest 9개, 총 13개 통과. 잘못된 매니페스트 환경 힌트보다 DB 환경으로 실제 Python이 실행되는 것, 등록 후 파일 변경에도 DB 정의 유지, 중복 ID/버전 거부와 계열 내 새 UUID·번호 발급, 형식·진입 경로·권한 검증을 확인했습니다.

## 공통 실행기 및 회전 샘플 적용 — 2026-12-04

상태: 구현. [ADR-062](../../decisions/ADR-062-common-python-plugin-runner.md)를 따릅니다. 등록된 포트 정의를 요청에 포함하고 공통 실행기가 JSON 처리·포트 매핑·동적 import·반환 검증을 수행합니다. runType이나 사용자 정의 입력 클래스, 기동 전수 탐색은 추가하지 않았습니다. 기존 샘플 코드를 삭제하고 이미지 회전 하나로 교체했으며 새로운 코드 식별자와 DB UUID를 사용합니다.

검증: ProcessorManifestTest 4개, StageExecutionTest 10개, StageExecutionCoordinatorTest 3개 총 17개와 Python 공통 실행기 unittest 4개(형식 오류 9개 세부 사례 포함)가 통과했습니다. 실제 샘플 등록→스테이지 저장·공개→이미지 회전→출력 아티팩트 조회에서 크기와 픽셀 위치를 검증했습니다. 선택 출력 빈 결과의 다음 노드 매핑과 기존 병렬 합류·실패·시간 초과·출력 롤백도 확인했습니다.
