# 설계 제안: Docker 기반 Python 플러그인 실행환경

- 종류: 백엔드 설계 제안
- 상태: 실행기 분리·이미지 경로·실행 그룹·파이프라인 모드 고정·임대와 독립적인 정리 정책 채택 · V57 구현
- 갱신일: 2026-12-27
- 작성일: 2026-12-25
- 담당: 백엔드 실행기
- 관련 문서: [Python 플러그인 계약](python-plugin-stage-design.md), [GPU 임대와 복구](gpu-lease-design.md), [실행 그룹 선택](../../decisions/ADR-104-execution-group-settings.md)

## 문제와 목표

플러그인마다 Python 버전과 CUDA 라이브러리 조합을 선택하고, 의존성이 같은 플러그인은 하나의 이미지를 공유한다. Java가 종료돼도 실행 중인 작업을 유지하고 새 JVM이 기존 시도를 찾아 완료할 수 있어야 한다.

## 범위와 제외 범위

Linux 운영 호스트에서 Docker 모드는 CPU·GPU 모두 시도 하나에 독립 컨테이너 하나를 배정한다. GPU에만 DB 임대를 적용한다. 기존 systemd와 Windows Job 경로를 유지한다. 네이티브 CPU 장애 복구 확대, 이미지 자동 빌드, 원격 Docker 호스트, GPU 메모리 분할은 범위에서 제외한다.

## 제안 설계

### 실행기 분리와 호출 흐름

[ADR-121](../../decisions/ADR-121-plugin-execution-runtime.md)에 따라 파이프라인의 장치 정책과 실행 방식을 독립적으로 선택한다. 아래는 역할별 구조다. 현재 네이티브 구현체는 GpuProcessGroup이며 Windows Job 처리도 이 클래스 안에 있다.

| 장치 | native | docker |
|---|---|---|
| CPU | PythonScriptRunner 직접 실행과 기존 결과 계약 유지 | Supervisor 실행. GPU 요청·임대 라벨·장치 노출·GPU 잔존 검사 생략 |
| GPU | Linux systemd 또는 Windows Job | 임대한 UUID 하나를 Docker에 전달 |

```text
StageExecutionService → StageExecutionCoordinator
  CPU native → PythonScriptRunner
  CPU Docker → DockerAttemptService → DockerClient
  GPU → GpuNodeExecutor → ExecutionRuntimeSelector → PluginExecutionRuntime
                                    ├─ GpuProcessGroup (systemd / Windows Job)
                                    └─ DockerExecutionRuntime → DockerClient
GpuRecoveryScheduler → GpuCompletionService / DockerAttemptService
```

- **service** — StageExecutionService가 DB 실행 계획과 권한을 확인한다. GPU 경로는 GpuLeaseService가 예약하고 GpuInputPreparation이 입력을 복사한다. GpuExecutionService가 승인과 식별자 저장을 맡고 GpuNodeExecutor가 순서를 제어한다. GpuExecutionEvidence는 종료 기록을 판정하고 GpuCompletionService는 종료·반납을 확정한다. 복구 스케줄러도 동일한 조회·종료·정리 절차를 사용한다.
- **domain** — PythonScriptRunner.resolve는 저장된 실행 모드에 맞게 진입점을 검증한다. ExecutionRuntimeSelector는 시도에 저장된 execution_group_type으로 SYSTEMD·WINDOWS_JOB은 GpuProcessGroup, DOCKER는 DockerExecutionRuntime을 선택한다. DockerClient가 로컬 이미지, 마운트, 장치 옵션, 동일성 검증과 CLI 응답 처리를 담당한다.
- **복구** — DockerAttemptService는 CPU Docker 전이와 CPU·GPU 공통 컨테이너 정리를 수행한다. DockerAttemptDao는 appSqlSessionTemplate을 주입한 MyBatisDockerAttemptDao와 DockerAttempt.xml을 통해 시도 행에 식별자와 관찰 시각을 저장한다. 행 잠금 전후 재조회는 세션 캐시를 비워 다른 JVM이 커밋한 상태를 확인한다.

#### 공통 실행 계약

PluginExecutionRuntime은 start, inspect, stop과 Linux GPU 검사에 필요한 cgroupId를 제공한다. resolve는 실행 계획에서 처리한다. create와 cleanup은 각 DB 전이 시점에 Docker 전용 경로에서 호출한다.

| 작업 | 책임 |
|---|---|
| resolve | 신규 실행용 PythonScriptRunner.Launch을 만든다. 네이티브 실행 파일과 호스트 진입점, Docker 이미지 ID와 컨테이너 진입점을 구분한다. 기존 실행 감시·결과 등록에는 호출하지 않는다. |
| create | Docker 컨테이너를 생성하고 검증한 ID를 반환한다. 네이티브는 이 단계에서 프로세스를 시작하지 않는다. |
| start | 최초 실행자가 승인된 실행을 한 번 시작한다. Docker는 DB 저장이 확인된 컨테이너 ID만 사용한다. |
| inspect | ExecutionGroupStatus에 생성 중·미시작·실행 중·종료·미발견·조회 불명 및 식별 결과를 구분해 반환한다. GPU 잔존 여부는 구현체가 해당 그룹 기준으로 검사한다. |
| stop | 검증된 대상에 종료를 요청한다. 종료 확인은 별도 조회로 수행한다. |
| cleanup | 종료가 확정된 실행 자원을 정리한다. 반복 호출해도 다른 시도나 호스트 출력은 삭제하지 않는다. |

Docker는 STARTING에서 이름 저장 → create → 컨테이너 ID 저장과 RUNNING 승인 커밋 → start → inspect 순으로 진행한다. 네이티브 GPU는 기존대로 RUNNING 승인 후 실행 그룹을 만든다. 외부 명령을 기다리는 동안 DB 잠금을 유지하지 않는다. 두 방식 모두 Supervisor 실행 시 파일 기반 시작권을 유지한다.

### 파이프라인 실행 모드 고정 (채택 · V57 구현)

[ADR-122](../../decisions/ADR-122-execution-mode-cleanup.md)에 따라 Spring 설정은 새 파이프라인을 접수할 때 한 번 읽는다. `pipeline_run.execution_mode`에 `NATIVE` 또는 `DOCKER`를 최초 실행 계획과 같은 트랜잭션에서 저장하고 이후 변경하지 않는다. CPU·GPU 선택과 독립적이다.

| 시점 | 실행 방식의 원본 |
|---|---|
| 최초 접수 | Spring 설정을 검증해 실행 행에 저장한다. 기존 실행을 다시 연결할 때 덮어쓰지 않는다. |
| 후속 스테이지·대기 노드·동일 파이프라인 내 재시도 | PipelineExecutionContext의 저장된 모드를 상속한다. 아직 attempt가 없어도 동일하다. |
| JVM 복구 | 상위 실행 ID로 컨텍스트를 복원한다. 승인된 시도는 실제 그룹 종류와 ID로 감시한다. 저장 정보가 모순되면 새 실행을 막고 기존 자원 추적은 유지한다. |
| 독립 스테이지 | 상위 파이프라인이 없으므로 접수 시 stage_run.execution_mode에 고정한다. |

Docker 도입 전의 기존 파이프라인은 NATIVE로 이관한다. 신규 행의 모드 누락이나 잘못된 값은 현재 설정으로 보정하지 않는다. 모드 고정은 이미지 태그나 설치 경로 전체를 동결하지 않는다. 새 시도는 저장된 모드로 runtime_ref를 검증하고 해당 런타임 또는 로컬 이미지가 없으면 준비 실패로 처리한다. 승인된 시도는 기존 식별자를 사용한다.

### 실행 시도와 컨테이너 생명주기 (정리 정책 채택 · V57 구현)

시도 하나가 소유할 수 있는 컨테이너는 최대 하나다. 재시도는 새 시도와 새 그룹 이름으로만 가능하다. 별도 컨테이너 테이블 없이 `processor_attempt`에 기록한다. GPU 임대는 장치 사용권만 관리한다.

```text
processor_run 1 ── N processor_attempt
                     ├─ GPU 시도에만 gpu_lease 0..1
                     └─ Docker 시도에만 컨테이너 0..1
```

#### DB 모델

| 위치 | 제안 | 규칙 |
|---|---|---|
| processor_attempt 기존 필드 | host_id, owner_instance_id, work_root_key, work_relative_path, prepared_at, execution_os, execution_group_type, execution_group_id | 공통 실행 정보로 매핑한다. Java의 GpuAttemptRow를 공통 실행 정보로 바꾸고 GPU 여부는 저장된 프로세서 장치 정책으로 판정한다. 임대 누락을 CPU로 간주하지 않는다. |
| processor_attempt 기존 시각 | execution_deadline_at, termination_requested_at, execution_finished_at | CPU Docker도 기한을 DB 시각으로 고정한다. 프로세스 종료와 결과 확정 시각을 구분한다. |
| processor_attempt 추가 | docker_image_id VARCHAR(128), container_id VARCHAR(64), container_cleaned_at TIMESTAMP WITH TIME ZONE | 이미지 ID와 이름은 STARTING에서 고정한다. 정상 승인 시 전체 컨테이너 ID를 RUNNING과 함께 저장하고 삭제 후에도 보존한다. 미승인 시도도 정리 중 확인한 ID를 감사용으로 남길 수 있다. 정리 시각은 아래 판정 규칙을 따른다. |
| 제약과 조회 | ck_processor_attempt_group 확장, docker_daemon_id와 container_id의 중복 방지 | Java 호스트 OS 기준 LINUX·WINDOWS와 DOCKER 조합을 허용한다. 기존 네이티브 조합과 과거 CPU 행은 유지한다. 호스트·작업 루트·그룹 종류·정리 시각으로 미정리 대상을 조회한다. |

시도에서 DOCKER는 Docker 실행을, SYSTEMD·WINDOWS_JOB은 네이티브 그룹을 뜻한다. 기존 그룹 없는 CPU 이력은 Docker로 해석하지 않는다. Docker 상태 문자열을 DB에 복제하지 않는다. 현재 상태는 데몬에서 확인하고 DB에는 승인, 식별자, 종료 의도, 종료 확정 및 정리 사실을 남긴다.

#### 승인과 실행

1. GPU는 기존 RESERVED → STARTING 절차를 따른다. 현재 GPU 시도 행은 예약 때부터 status가 RUNNING이므로 이 값이나 그룹 이름만으로 실행을 승인하지 않는다. Docker GPU의 승인 기준은 임대 RUNNING과 검증된 container_id 및 실행 기한의 원자적 커밋이다.
2. CPU Docker는 GPU 임대 없이 같은 준비·승인 경계를 적용한다. CPU 준비 상태는 processor_attempt.status에 STARTING을 사용한다. 준비 시도에 작업 경로와 준비 기한을 저장하고 생성 검증 후 같은 행에서 RUNNING으로 전환한다. 소유 JVM 종료가 확인되거나 준비 기한이 만료되면 미승인 시도를 실패 또는 시간 초과로 종결하고 정리한다.
3. 입력과 요청, 시작권을 준비한 뒤 STARTING을 유지한 채 이름·이미지 ID를 커밋한다. create 완료 후 아래 [실행 승인 절차](#실행-승인과-파일-기반-시작권)에 따라 실행 기한을 고정한다. 승인 커밋이 확인되지 않으면 start를 호출하지 않는다.
4. STARTING에서 소유 JVM이 살아 있고 준비 기한 내이며 종료 요청이 없으면 미발견·created 모두 정상 준비 구간이다. RUNNING에서 created는 시작 직전일 수 있으나 미발견은 정상 생성 구간이 아니다. 최초 실행자만 start를 한 번 요청한다. 확정 오류는 종료 요청으로 기록하고 응답 불명 시 재시작하지 않는다.
5. 전이마다 기존 stage_run → processor_run → gpu_device → gpu_lease → processor_attempt 잠금 순서를 지킨다. CPU는 장치와 임대 잠금을 건너뛴다. 외부 호출 후에는 시도·그룹·컨테이너 ID와 상태를 다시 확인한다. 시작 직전 임대 재잠금은 추가하지 않는다.

#### 종료와 결과 확정

| 상황 | CPU Docker | GPU Docker |
|---|---|---|
| JVM 종료 후 실행 중 | 기한까지 감시한다. 자동 재실행하지 않는다. | 기존 시도를 감시하고 GPU 임대를 유지한다. |
| 기한 만료 | 종료 요청 기록 → 시작권 회수 시도 → 필요 시 stop·강제 종료 → 재조회 | 동일 절차 후 해당 그룹의 GPU 사용 종료까지 확인한다. |
| 정상 종료 증거 확인 | execution_finished_at과 FINALIZING을 커밋한다. | 같은 커밋에 임대 RELEASED를 포함한다. |
| 실패·시간 초과 확정 | 종료 시각과 FAILED 또는 TIMED_OUT을 기록한다. | 동일하게 기록하고 같은 트랜잭션에서 반납한다. |
| 결과 등록 | 호스트의 result.json·출력 검증과 누락분 등록을 거쳐 SUCCEEDED 또는 FAILED로 확정한다. | 동일하다. GPU를 다시 임대하지 않는다. |

CPU Docker의 기존 시도 감시와 결과 확정까지를 이번 제안의 범위로 둔다. 네이티브 CPU 장애 복구 확대와 실패한 CPU 작업 자동 재시도는 제외한다. 스테이지 복구가 임대 없는 Docker 시도를 실패로 선점하지 않도록 장치 판정 후 분기한다. 종료 불명 상태에서는 종료 시각을 기록하지 않는다.

#### 정리와 재기동 복구 (채택 · V57 구현)

컨테이너 이름을 저장한 시점부터 추적한다. `processor_attempt.container_cleaned_at`은 정리 완료를 뜻하며 실제 삭제 일시와 구분한다. GPU 반납 시각이나 시도 성공 여부로 추론하지 않는다. 정리 실패는 정리 시각을 비워 두고 재시도한다. 반납한 GPU를 다시 확보하거나 완료된 작업을 재실행하지 않는다.

같은 스케줄러에서 아래 세 경로를 독립적으로 처리한다. 모두 해당 호스트·작업 루트에 한정한다. 정상 실행기도 같은 정리 절차를 호출할 수 있다.

1. **감시** — 기존 activeGpu는 임대 복구에 유지한다. CPU Docker는 종료 미확정 시도를 별도 조회한다. FINALIZING 재처리는 CPU도 조회하며 GPU는 반납 확인 후에만 진행한다. 두 경로 모두 현재 Spring 모드로 기존 실행을 재해석하지 않는다.
2. **정리** — DOCKER이고 그룹 이름이 있으며 container_cleaned_at이 NULL인 시도 중 실행 종료가 확인됐거나 미승인 상태로 종결된 건을 조회한다. 임대와 상위 실행 상태, container_id 또는 execution_finished_at의 존재를 필수 조건으로 두지 않는다. 정상 준비·실행 중인 시도는 제외한다. FINALIZING부터 삭제할 수 있다.
3. **지연 생성 대조** — STARTING에서 전송한 create가 부재 확정 뒤에도 완료될 수 있다. 로컬 관리 라벨 목록과 DB를 대조한다. DB 행이 없거나 데몬·시도 식별이 불명확하면 자동 삭제하지 않는다. 동일 시도가 재발견되면 아래 재발견 규칙을 적용한다.

이름은 발견에만 사용한다. 관리 라벨, 시도 ID, 그룹 이름, 이미지 ID, GPU인 경우 임대 ID, 저장된 컨테이너 ID가 있으면 그 값까지 대조한다. 삭제는 검증된 전체 ID로만 수행한다. 삭제 성공 후 DB 기록 전 JVM이 죽으면 아래 부재 판정 절차에 따라 정리 완료를 기록한다. 조회 장애는 부재로 취급하지 않는다. 실행 중인 대상은 정상 정리 경로에서 강제 삭제하지 않는다. 작업 디렉터리와 출력은 삭제 대상에서 제외한다.

#### 장기 미발견 판정 (채택 · V57 구현)

[ADR-124](../../decisions/ADR-124-container-absence.md)에 따라 다음 Spring 기본값을 사용한다. 판정은 동일한 시도에 대해 두 조건을 모두 충족해야 한다.

```yaml
app:
  stage-execution:
    docker:
      cleanup:
        absence-confirmation-duration: 24h
        absence-confirmation-count: 3
```

| processor_attempt 컬럼 | 의미 |
|---|---|
| container_deleted_at | 실제 삭제 성공을 확인한 시각. 확인하지 못한 경우 NULL |
| container_cleaned_at | 삭제 또는 장기 부재로 정리를 완료한 시각 |
| container_cleanup_reason | 미완료는 NULL, 완료는 REMOVED 또는 ABSENT_CONFIRMED |
| container_absent_since | 연속 미발견 구간의 첫 정상 확인 시각 |
| container_absence_count | 서로 다른 감시 주기에서 인정한 연속 미발견 횟수. 초기값 0 |
| container_last_checked_at | 마지막 관찰을 반영한 DB 시각. 중복 집계와 뒤늦은 응답 판정에 사용 |

시각은 TIMESTAMP WITH TIME ZONE으로 저장한다. 관찰 진행 정보는 재기동 후에도 이어서 사용한다. 데몬 조회는 DB 잠금 밖에서 수행한다. 반영 시 시도 행을 잠그고 조회 전의 마지막 관찰 시각·정리 여부·대상 식별자를 재검사한다. 이미 갱신된 관찰 결과를 덮어쓰지 않는다. DB 시각 기준 감시 주기 하나에 횟수는 최대 한 번 증가시키고, 장애나 재발견은 같은 주기에도 연속성을 끊는다. 단순히 조회를 건너뛴 시간은 확인 횟수에 포함하지 않는다.

정리 후보 SQL에서 DB 현재 시각과 `container_absent_since`로 [재확인 구간](../../operations/deployment.md)을 선택하고 `container_last_checked_at` 기준으로 검사 시점이 된 행만 읽는다. 최초 확인과 실행 중인 CPU 감시는 이 대기 조건에서 제외한다. 목록에서 조회한 실행 정보와 컨테이너 식별자를 그대로 사용한다. Docker 응답을 반영할 때는 `processor_attempt` 행만 잠그는 단일 조회로 현재 상태를 확인한다. 부재 확정 이후 관리 라벨로 재발견한 이름들은 한 번에 조회한다.

- 실제 삭제 성공 응답과 부재를 확인하면 `container_deleted_at`에 삭제 성공 확인 시각을 남기고 `container_cleaned_at`을 함께 기록한다. 삭제 시각을 알 수 없는 경우 추정해 채우지 않는다. 두 컬럼은 TIMESTAMP WITH TIME ZONE이다.
- 미승인 종결 또는 실행 종료 확인 후에만 부재 관찰을 시작한다. 대상 호스트·데몬과 작업 루트를 확인하고 이름 및 알고 있는 전체 ID 모두에서 명확한 미발견 응답을 받아야 한다. 첫 확인 시각과 연속 확인 횟수를 DB에 저장한다. 서로 다른 감시 주기만 집계하고 재발견·조회 장애·식별 불일치 시 연속 관찰을 초기화한다.
- 기본값은 첫 확인부터 24시간 이상 경과하고 정상 미발견이 연속 3회 이상인 경우다. 최종 재조회는 별도 횟수로 세지 않는다. 부재를 재확인하고 시도 행을 잠가 종결 여부·관찰 정보·식별자를 재검증한다. `container_cleaned_at`과 `ABSENT_CONFIRMED`를 함께 저장하고 `container_deleted_at`은 NULL로 둔다. 삭제 성공 확인 건은 `REMOVED`로 기록한다. 미생성, 외부 삭제, 삭제 응답 유실을 임의로 단정하지 않는다.
- 부재 관찰 기간은 정리 기록을 위한 값이다. GPU 반납을 이 기간만큼 지연하지 않으며 시간 경과만으로 반납하지도 않는다. 종료·시작 차단·GPU 사용 종료가 불명확하거나 데몬 장애가 장기화하면 운영 확인 대상으로 남긴다. 정리 후에도 관리 라벨 대조는 유지한다.

### 실행환경 선택과 CUDA 공유

[ADR-116](../../decisions/ADR-116-runtime-ref.md)에 따라 기존 `processor_version.runtime_ref`(필수, 최대 200자)를 재사용한다. 접수 시 `app.stage-execution.execution-mode`에서 고정한 값이 `NATIVE`이면 `runtimes`의 같은 키로 Python 실행 파일을 찾는다. `DOCKER`이면 [ADR-114](../../decisions/ADR-114-docker-image-root.md)에 따라 다음 값을 조합한다.

| 구분 | 예시 |
|---|---|
| Spring `app.stage-execution.docker.image-root` | `image-ai` |
| DB `processor_version.runtime_ref` | `vision/yolo:v1` |
| Java가 결정한 실행 이미지 | `image-ai/vision/yolo:v1` |

등록 요청의 `runtimeRef`와 실행 시 DB 값을 동일한 방식으로 검증한다. Docker에서는 네이티브 설정 목록과 대조하지 않는다. 실행 방식은 문자열 형태로 추측하지 않으며 조회 실패 시 다른 방식으로 전환하지 않는다. 복구 시에는 현재 설정으로 다시 해석하지 않고 시도에 고정한 실행 방식과 식별자를 사용한다.

개발과 운영 모두 루트에 로컬 이미지 이름의 공통 접두사만 지정한다. 레지스트리 주소와 파일시스템 경로는 사용하지 않는다. Java는 루트 끝의 슬래시를 제거한 후 상대 참조와 슬래시 하나로 연결한다. 상대 참조에는 태그 또는 다이제스트를 명시한다. 스킴, 별도 레지스트리 주소, 선행 슬래시, 빈 경로 요소, `.`과 `..` 경로 요소는 허용하지 않는다. 루트나 매핑이 없으면 실행을 거부한다. 학습과 추론은 같은 이미지를 공유하면서 서로 다른 `code_ref`를 사용할 수 있다.

| 위치 | 구성 및 책임 |
|---|---|
| Linux 호스트 | NVIDIA 드라이버, NVIDIA Container Toolkit, Docker Engine을 관리한다. Java가 DB에서 임대한 GPU UUID 하나만 장치 요청에 지정한다. |
| 공통 이미지 | CUDA Runtime, cuDNN, Python, 프레임워크를 호환되는 조합으로 고정한다. 같은 호스트의 이미지들은 동일한 베이스 레이어를 재사용한다. |
| 컨테이너 | Supervisor가 이미지의 Python으로 실행되고 Runner는 같은 인터프리터를 사용한다. GPU 선택은 기존 Runner의 CUDA 초기화 전 설정과 일치시킨다. |

이미지 레이어 공유는 저장 공간을 줄인다. 각 프로세스의 GPU 메모리는 별도로 소비되므로 기존 임대 정책을 유지한다. 호스트 드라이버가 이미지의 CUDA 요구 조건을 충족하는지 배포 전에 확인한다.

### 작업 디렉터리와 플러그인 경로

Java가 호스트에서 기존 시도 디렉터리를 만들고 입력 복사와 요청 파일 작성을 완료한다. Docker Engine이 실행되는 호스트에서 다음 경로를 바인드 마운트한다.

| 호스트에서 Java가 결정하는 경로 | 컨테이너 경로 | 권한 |
|---|---|---|
| 버전이 고정된 플러그인 디렉터리 | `/plugin` | 읽기 전용 |
| 공통 Supervisor·Runner·로그 모듈 디렉터리 | `/runtime` | 읽기 전용 |
| 작업 루트 아래 해당 실행과 시도의 디렉터리 | `/work` | 읽기·쓰기 |

작업 디렉터리는 `/work`로 지정한다. Java는 등록된 진입점이 플러그인 디렉터리 안에 있는지 확인한 뒤 상대 경로를 `/plugin` 아래로 변환한다. 예를 들어 진입점이 `src/processor.py`이면 다음 인자를 전달한다.

```text
/opt/venv/bin/python /runtime/plugin_supervisor.py
  --entry /plugin/src/processor.py
  --attempt-id <attempt_id>
  --group-id <execution_group_id>
```

Supervisor는 현재 작업 디렉터리에서 시작권을 획득하고 Runner에 진입점과 `request.json`, `result.json`을 전달한다. 요청의 파일 경로는 작업 디렉터리 기준 상대 경로를 유지한다. 컨테이너 삭제 후에도 로그와 종료 기록, 출력은 호스트에 남는다. 일반 출력은 원본 경로를 등록하고 보호 출력만 별도 게시한다. 후속 입력은 기존대로 복사한다.

### 이미지 빌드와 사전 배포

- 공통 Linux 이미지에 Python, PyTorch GPU 배포판과 CUDA 런타임 의존성을 고정한다. 플러그인별 추가 패키지는 같은 베이스를 `FROM`으로 상속한 이미지에 설치한다. 소스만 바뀌면 외부 마운트 버전을 교체한다.
- 파생 이미지 빌드 예시에서는 `pip freeze` 결과를 임시 제약 파일로 사용한다. 기존 패키지와 호환되는 조합이 없으면 빌드를 실패시킨다. 로컬 설치 경로가 섞인 제약은 사전에 정리한다. `pip check` 외에 실제 GPU 연산도 별도로 검증한다.

```dockerfile
FROM image-ai/pytorch:py311-cu124-v1
RUN --mount=type=secret,id=pip_conf,target=/etc/pip.conf,required=true \
    python -m pip freeze > /tmp/constraints.txt \
    && python -m pip install --no-cache-dir -c /tmp/constraints.txt ultralytics \
    && python -m pip check \
    && rm /tmp/constraints.txt
```

- 사내 Nexus PyPI 그룹 주소와 인증정보는 빌드 시 `--secret id=pip_conf,src=./pip.conf`로 전달한다. Nexus는 빌드 시 Python 패키지 공급에만 사용한다.
- 개발·운영 실행 호스트에서는 이미지 레지스트리에서 내려받지 않는다. 예를 들어 빌드 환경에서 `docker save -o pytorch.tar image-ai/vision/pytorch:py311-cu124-v1`로 내보낸 파일을 전달하고 실행 호스트에서 `docker load -i pytorch.tar`로 미리 등록한다. Java는 조합한 이름으로 로컬 이미지를 조회하고 불변 이미지 ID를 시도에 기록한다. 이미지가 없으면 준비 오류로 종료한다. `docker create --pull=never`로 실행 중 다운로드도 차단한다.
- Windows 개발은 WSL2 기반 Docker Desktop에서 동일 아키텍처의 Linux 이미지를 사용한다. WSL2 GPU 지원을 사용할 수 없으면 기존 네이티브 실행 경로를 유지한다.

### 실행 그룹과 GPU 선택

[ADR-115](../../decisions/ADR-115-docker-execution-group.md)에 따라 Docker에서는 별도 systemd Unit이나 Windows Job을 만들지 않는다. Java가 발급한 Docker 호환 `execution_group_id`를 컨테이너 이름으로 사용한다. DB 임대가 선택한 GPU UUID 하나만 노출하고 컨테이너에서는 `cuda:0`을 사용한다. Docker 경로에서는 Runner가 호스트 장치 번호로 다시 필터링하지 않는다. 네이티브 Runner의 기존 설정은 유지한다. 장치 노출과 별개로 동시 사용량은 DB 임대가 통제한다.

다음은 명령 형태를 설명하는 예시다. 꺾쇠 부분은 Java가 실제 인자로 치환한다.

```text
docker create --pull=never --restart=no --name <execution_group_id>
  --label image-ai.managed=true --label attempt_id=<attempt_id> --label lease_id=<lease_id>
  --label execution_group_id=<execution_group_id>
  --gpus device=<gpu_uuid> --workdir /work
  --mount type=bind,src=<plugin_dir>,dst=/plugin,readonly
  --mount type=bind,src=<runtime_dir>,dst=/runtime,readonly
  --mount type=bind,src=<attempt_dir>,dst=/work
  --entrypoint /opt/venv/bin/python <image_id>
  /runtime/plugin_supervisor.py --entry /plugin/src/processor.py
  --attempt-id <attempt_id> --group-id <execution_group_id>

docker start <container_id>
```

### 실행 승인과 파일 기반 시작권

[ADR-123](../../decisions/ADR-123-docker-create-before-running.md)에 따라 Docker는 STARTING에서 컨테이너를 생성한다. RUNNING은 실제 프로세스 생존이 아닌 실행 승인이다. 승인 뒤 같은 시도를 WAITING으로 되돌리지 않는다. 승인 전 GPU 소유 JVM 장애는 기존 미시작 복구 규칙을 적용하고 이전 시도의 이름과 정리 정보는 보존한다. 새 시도는 새 이름과 경로를 사용한다.

[ADR-119](../../decisions/ADR-119-docker-launch-claim.md)에 따라 다음 순서를 사용한다. 호스트의 시도 디렉터리와 컨테이너의 `/work`는 같은 파일을 가리켜야 하며 양쪽에서 동일 디렉터리 내 원자적 이름 변경을 지원해야 한다.

1. **준비** — STARTING 중 Java가 시도 디렉터리에 빈 `launch.ready`를 한 번만 만든다. 복구 시 다시 만들지 않는다. 소유권·상태·기한을 확인하고 Java가 발급한 `execution_group_id`와 실행 방식, 이미지 ID, Docker 데몬 ID, 코드 버전을 STARTING 상태로 커밋한다. 이름 저장 커밋이 불명확하면 create를 호출하지 않는다.
2. **생성과 승인** — 잠금 밖에서 `docker create --name <execution_group_id>`를 호출한다. 응답 유실 시 같은 이름으로 조회하며 재생성하지 않는다. 최초 실행자만 라벨·이미지·미시작 상태와 전체 ID를 검증하고 [기존 순서](gpu-lease-design.md)로 행을 잠근다. 소유권·권한·STARTING·준비 기한·종료 요청 없음을 재검사해 `container_id`, 실행 기한과 RUNNING을 한 번에 커밋한다. 전이 거부 시 시작하지 않고 정리한다. 커밋 결과가 불명확하면 DB와 데몬을 대조하며 임의로 시작하거나 삭제하지 않는다.
3. **시작** — 최초 실행기만 기한이 남은 미시작 컨테이너에 대해 검증한 ID로 `docker start`를 호출한다. 직전 임대 행 재잠금은 생략하며 Docker 응답을 기다리는 동안 DB 잠금을 보유하지 않는다. 공통 Supervisor를 진입점으로 강제한다. Supervisor는 CUDA 초기화와 Runner 생성 전에 `/work/launch.ready`를 `launch.claimed`로 원자적으로 변경해야 한다. 실패하면 Runner 실행과 결과 게시 없이 종료한다.
4. **종료와 경합** — 실행기와 스케줄러는 같은 DB 기한을 사용한다. 종료 측은 대상 행을 잠그고 상태를 검증한 뒤 종료 요청을 기록한다. GPU 임대는 RUNNING으로 유지하고 processor_attempt.termination_requested_at을 한 번만 기록한다. 이후 Java가 `launch.ready`를 `launch.closed`로 원자적으로 변경한다.
   - `closed`가 확정되면 늦게 시작된 Supervisor도 Runner를 실행할 수 없다. 컨테이너 생성·시작 요청 자체는 지연 처리될 수 있으므로 정리 절차를 계속한다.
   - `claimed`이면 DB 종료 요청이 먼저 기록됐더라도 실행 가능성이 있다. 임대를 유지하고 실제 종료를 확인한다. 파일 누락, 마운트 오류 등으로 판정할 수 없어도 반납하지 않고 재조회한다.
5. **정리** — 시작권 경합 결과와 컨테이너 상태를 재조회한다. 시간 초과 시 실행 중이면 `docker stop`에 Spring 종료 유예시간을 적용한다. 미시작 또는 강제 정리가 필요한 컨테이너는 식별자를 검증한 뒤 `docker rm -f <container_id>`로 제거하고 삭제를 확인한다. 뒤늦게 생성된 미시작 컨테이너도 동일하게 정리한다. 반납 후 재생성이나 이름 기반 시작은 금지한다.
6. **반납** — 실행 종료, 미처리 시작 가능성 해소, 기존 GPU 사용 종료 조건을 모두 확인한다. 동일 행을 다시 잠그고 상태와 버전을 재검사해 한 번만 반납한다. 정상 종료는 기존 규칙대로 `FINALIZING` 전환과 임대 `RELEASED`를 한 트랜잭션에 처리한다. 실패·시간 초과는 해당 종료 사유를 보존한다.

### JVM 장애와 응답 유실 복구

DB 잠금은 Docker 요청을 롤백하지 못한다. 시작 응답이나 커밋 결과가 불명확하면 같은 시도를 다시 시작하지 않는다. 특히 `docker start`는 종료된 컨테이너도 재실행할 수 있다. 자동 재시작과 자동 삭제를 끄고 최초 JVM 종료만으로 실행 중인 컨테이너를 중단하지 않는다.

| 관찰 결과 | 실행기·스케줄러 처리 |
|---|---|
| `running` | 기존 실행을 감시한다. 기한 만료 또는 종료 요청 시 종료 절차로 진행한다. |
| 미발견 | STARTING은 정상 준비 구간을 보호한다. 소유 JVM 종료 확인·기한 만료·종료 요청 시 미승인 종결과 시작권 회수를 처리한다. RUNNING은 저장된 전체 ID와 이름으로 재조회한다. 단일 미발견으로 반납하지 않는다. 시작 가능성 해소, 실행 및 GPU 사용 종료를 확인한 뒤 종료 기록을 판정한다. 이후 장기 미발견 규칙을 적용한다. |
| `created` | STARTING과 RUNNING 모두 최초 실행자의 정상 시작 구간을 보호한다. 복구자가 대신 시작하지 않는다. 소유 JVM 종료 확인, 기한 만료 또는 종료 요청 시 시작권 회수를 시도하고 동일성을 검증한다. 회수 후에도 미시작이면 해당 ID로 삭제하고 지연된 시작 가능성이 해소됐는지 확인한다. |
| `exited` | 재시작하지 않는다. 호스트 종료 증거를 확인한다. 정상 경로에서는 DB 처리 후 해당 컨테이너를 삭제한다. |
| 데몬 장애, 식별자 불일치, 시작·삭제 결과 불명 | 실행 종료나 지연 시작 차단이 불명확하면 임대를 유지한다. 종료와 GPU 사용 해제가 확정된 뒤의 삭제 오류는 정리만 재시도한다. 다른 시도의 컨테이너는 건드리지 않는다. |

호스트의 `exit.json`이 최종 누락되면 실패 처리한다. 성공 시 `result.json`과 출력 파일을 대조하고 기존 후처리에서 누락된 연결만 확정한다. 반납 이후 복구도 동일하며 GPU를 다시 임대하지 않는다.

Linux에서 GPU 사용 PID는 `nvidia-smi`와 `docker top` 또는 `/proc/<pid>/cgroup`을 대조해 추적한다. 독립 PID namespace를 사용하고 호스트 PID 공유는 금지한다. CUDA 초기화 전 자식은 GPU 목록에 없을 수 있고 컨테이너 종료 뒤에도 GPU 자원 해제가 지연될 수 있다. PID 목록만으로 반납하지 않는다. WSL2에서는 GPU 프로세스 조회가 제한될 수 있다.

## 대안과 장단점

- 호스트 CUDA 전체를 마운트하면 이미지 용량을 줄일 수 있으나 호스트 업데이트가 기존 환경에 영향을 준다.
- 플러그인까지 이미지에 포함하면 단일 다이제스트로 코드를 고정할 수 있다. 코드 변경 시 이미지 재배포가 필요하다.
- 실행환경만 이미지로 관리하면 여러 플러그인이 공유하기 쉽다. 재현성을 위해 마운트하는 코드 버전도 별도로 보존해야 한다. 이 방식을 우선 검토한다.

## 보안·운영

Docker 제어 권한은 신뢰된 실행기로 제한한다. 플러그인에 Docker 소켓을 노출하지 않는다. 요청자가 임의 이미지나 호스트 경로를 지정할 수 없도록 한다. Linux에서는 Spring의 `app.stage-execution.docker.os.user`와 `app.stage-execution.docker.os.group`을 기동 시 조합해 `--user 사용자:그룹`으로 전달한다. 두 값 모두 이름 또는 번호를 지원하며 사용자 `root`와 UID 0은 거부한다. 컨테이너 생성 시 호스트 계정을 조회하지 않는다. Supervisor가 권한 0600으로 저장한 종료 증거를 복구 JVM도 읽을 수 있도록 [서비스 계정 설정](../../operations/deployment.md#docker-이미지-등록과-db-이관-절차)을 유지한다.

## 구현 및 검증 계획

1. 같은 이미지에서 서로 다른 플러그인 두 개와 하위 디렉터리 진입점을 실행하고, 다른 이미지에서 Python 버전 변경을 확인한다.
2. 임대한 GPU만 노출되는지 확인하고 컨테이너 삭제 후 원본 출력 조회와 보호 복사, 후속 입력 복사를 검증한다.
3. 시작 전후 JVM 종료, Docker 조회 장애, 시간 초과, 반납 후 결과 복구에서 중복 실행과 조기 반납이 없는지 확인한다.

4. 실제 바인드 마운트에서 Java와 Supervisor가 각각 먼저 이름을 변경하는 경우를 검증한다. 회수 후 지연 시작 시 Runner 실행이 0건인지, 획득 후 종료 전까지 임대가 유지되는지 확인한다. 생성 지연, 시작 응답 유실, 파일 접근 실패, 삭제 중 JVM 장애에서도 재시작과 이중 반납이 없어야 한다.
5. 이미지 누락 시 외부 다운로드가 없는지, GPU 초기화 전 자식까지 종료되는지 확인한다.

6. 네 가지 조합에서 장치 노출과 임대 건수를 검사한다. A 완료 후 B의 시도 생성 전에 설정을 바꾸고 JVM을 재기동한다. 기존 파이프라인의 B와 재시도는 원래 모드, 새 파이프라인은 변경된 모드여야 한다. 양방향 전환을 검증한다.
7. 반납 커밋 직후와 삭제 응답 유실 시점에 JVM을 중단하고 재기동해 컨테이너 정리와 출력 보존을 확인한다.
8. CPU Docker의 준비 중단·정상 종료·시간 초과·FINALIZING 복구에서 임대 생성이 0건인지 확인한다. 두 JVM이 동시에 처리해도 결과는 한 번만 등록해야 한다.
9. 정리 시각 기록 이후 지연 생성된 컨테이너, 라벨 불일치, 데몬 장애를 재현해 동일 시도만 삭제하고 다른 작업은 유지하는지 검증한다.
10. STARTING 이름 커밋 직후, create 완료 직후, RUNNING 커밋 직후에 각각 JVM을 종료한다. 앞의 두 경우는 복구자가 시작하지 않고 이름으로 정리하며, 마지막 경우는 저장한 ID로 조회한다. 장기 미발견 판정 중 데몬 오류가 끼면 삭제 시각과 정리 시각이 모두 비어 있어야 한다.
11. 24시간 미만에 3회, 24시간 이후 2회만 확인한 경우 모두 미완료로 유지한다. 두 JVM이 같은 주기에 관찰해도 한 번만 집계하고 재기동 뒤 24시간·3회와 최종 부재를 충족하면 ABSENT_CONFIRMED로 한 번만 확정한다. 삭제 성공은 REMOVED로 별도 검증한다.
12. 이름이 저장된 STARTING에서 승인·만료·재예약을 경합시키고 종료 요청 커밋 직후와 시작권 회수 직후에 JVM을 중단한다. 두 JVM이 재처리해도 재시작 없이 반납은 한 번이어야 한다. 기존 네이티브 RUNNING 종료 요청도 검증한다.
13. 다른 데몬의 미발견, 부재 확정 후 재발견 및 삭제 실패, paused·restarting·removing·dead를 각각 재현한다. 잘못된 대상 삭제, 조기 반납, 정리 재시도 누락이 없어야 한다.

## 구현 및 추가 검증 기준

다음 항목은 기존 네이티브 경로와 Docker 경로가 다른 지점이다. 실행 모드 고정과 임대에 독립적인 정리는 채택했다. Docker는 GPU UUID를 장치 옵션으로만 전달하고 Runner의 호스트 GPU 환경 설정을 생략한다. CPU와 GPU 모두 실행 로그 설정을 전달한다.

| 우선순위 | 누락 또는 충돌 | 완료 조건 |
|---|---|---|
| 높음 | V49 제약은 LINUX/SYSTEMD와 WINDOWS/WINDOWS_JOB만 허용한다. 현재 모델은 그룹 정보를 GPU 정보에 묶는다. | Docker 호스트 OS 조합, 임대 없는 CPU 시도, 이름·컨테이너 ID·이미지 ID를 저장하고 복구할 수 있어야 한다. |
| 높음 | 정상 생성 중에도 미발견 또는 created가 보인다. 기존 종료 판정은 그룹 부재 시 시작권 회수를 시도한다. | 소유 JVM이 살아 있고 기한 내인 생성 구간을 보호한다. 시작 응답 유실 후에도 중복 시작하지 않는다. |
| 높음 | activeGpu 조회는 반납된 임대와 CPU 시도를 제외한다. DB 확정 직후 JVM이 죽으면 삭제가 누락될 수 있다. | 반납·결과 확정과 독립적으로 미정리 대상을 다시 찾고 지연 생성과 삭제 응답 유실도 동일성 검증 후 처리한다. CPU 작업 재개 여부와 무관하게 정리해야 한다. |
| 높음 | Runner는 요청에 gpu가 있으면 CUDA_VISIBLE_DEVICES를 설정한다. CPU 직접 실행 요청에는 Supervisor가 요구하는 execution.logging이 보장되지 않는다. | Docker 장치 노출과 Runner 설정이 충돌하지 않고 CPU 컨테이너에서도 로그·시작권·종료 기록이 정상 동작해야 한다. |
| 중간 | runtime_ref는 모드에 따라 의미가 다르다. | 대기 노드도 접수 당시 모드로 검증한다. 호환되지 않는 경우 자동 대체 실행을 금지한다. |

### 추가 복구 정책 5건 (채택 · V57 구현)

[ADR-125](../../decisions/ADR-125-runtime-recovery.md)와 [ADR-126](../../decisions/ADR-126-running-termination.md)에 따라 다음 규칙을 적용한다.

1. **미실행 판정** — Docker는 `processor_attempt.execution_approved_at`(TIMESTAMP WITH TIME ZONE)을 검증된 컨테이너 ID 및 RUNNING과 함께 한 번만 기록한다. 현재 GPU 임대가 RESERVED·STARTING이고 승인 시각이 없을 때만 미승인 회수를 허용한다. CPU는 STARTING과 승인 시각을 검사한다. 미승인 실패·반납한 이전 시도의 재예약 판정에도 승인 이력을 사용한다. 이름이나 정리 중 확보한 ID는 승인 증거가 아니다. 준비 완료·승인·회수·다음 시도 번호 조회 모두에 적용하고 네이티브의 기존 그룹 ID 판정은 유지한다.
2. **RUNNING 종료 요청 복구** — [공통 GPU 복구 규칙](gpu-lease-design.md)을 따른다. 종료 의도가 이미 커밋됐으므로 소유 JVM 생존이나 기한을 기다리지 않고 시작권 회수·종료·잔존 검사·조건부 반납을 이어간다. 재실행은 금지한다. CPU Docker는 임대 없이 종료 요청 시각으로 같은 절차를 재개한다.
3. **데몬 식별** — 이미지 조회와 create에 사용할 Docker Engine ID를 `processor_attempt.docker_daemon_id`에 이름과 함께 저장한다. 생성·시작·조회·종료·삭제·라벨 대조 시 같은 연결 대상과 ID를 확인한다. 불일치나 확인 실패 시 제어 명령과 부재 확정을 차단하고 연속 집계를 초기화한다. 기존 ID를 자동 교체하지 않는다. 원래 대상 복구 또는 운영 확인이 필요하다.
4. **부재 확정 후 재발견** — 데몬·라벨·이름·이미지·기존 ID를 대조하고 시도 행을 잠근다. 사유가 여전히 ABSENT_CONFIRMED이면 기존 판정 시각을 `container_last_absent_confirmed_at`에 보존한다. 같은 커밋에서 확인된 전체 ID를 고정하고 정리 완료 시각·사유와 연속 관찰 정보를 초기화한다. 삭제 전에 정리 대기로 복귀하므로 실패해도 다음 주기에 재시도한다. 실행 결과와 임대는 변경하지 않는다. 미시작 확인 또는 실제 종료 확인 후에만 삭제한다. 예상 밖의 실행 중 대상은 별도 종료 확인이 필요하다.
5. **Docker 특수 상태** — 아래 상태는 단독으로 종료 또는 삭제 성공의 증거가 되지 않는다. 종료와 GPU 사용 해제가 확인되기 전에는 임대를 유지한다.

| 상태 | 처리 |
|---|---|
| paused | 기존 기한을 유지하고 감시한다. 기한 만료 또는 종료 요청 시 시작권을 확인하고 강제 종료 절차를 수행한다. 임의로 작업을 재개하지 않는다. |
| restarting | 자동 재시작 금지 정책 위반으로 종료를 요청한다. 추가 시작 없이 정지와 잔존 프로세스를 확인한다. |
| removing | 삭제 명령을 중복 발행하지 않고 재조회한다. 삭제 성공을 직접 확인하지 못했다면 기존 장기 부재 규칙을 적용한다. |
| dead | 실행 그룹과 GPU 잔존 여부를 확인하고 검증한 전체 ID로 강제 정리한다. 실패하면 정리 대기 상태를 유지한다. |
| 그 밖의 미지원 상태 | 조회 불명으로 유지하고 재조회한다. 미발견 횟수에 포함하지 않는다. |

## 결정 및 결과

장기 미발견 기준과 정리 기록은 ADR-124로 채택했다.

이미지 매핑 컬럼은 `processor_version.runtime_ref`로 확정했다. 실행기 분리와 초기 Docker CLI 사용을 채택했다. V57에 시도별 복구 스키마를 추가했다. 이미지의 Python 명령은 app.stage-execution.docker.python으로 지정하며 기본값은 python이다. 예시의 /opt/venv/bin/python은 해당 경로를 지정한 경우다.

Docker CLI, systemd, nvidia-smi 제어 명령은 `GroupCommand`에서 stdout과 stderr를 동시에 분리해 읽는다. stdout만 파싱에 사용한다. stderr는 앞 64 KiB까지 보관하고 나머지도 끝까지 읽는다. 정상 종료 시 stderr가 있으면 Java 앱에 WARN으로 기록한다. 시작 실패, 비정상 종료, 시간 초과 등은 ERROR로 기록하고 예외를 던진다. 비정상 종료 시 종료 코드와 stderr를 포함하며 시간 초과 시점까지 수집한 stderr도 남긴다. Docker 컨테이너 부재를 확인하는 `inspect`의 예상 실패는 전체 목록으로 재확인한 후 부재 상태로 처리하며 ERROR를 남기지 않는다. 그 밖의 Docker 오류는 예외로 전파한다. 플러그인 자체의 실행 로그는 Supervisor가 별도로 관리한다.

### 2026-12-31 GPU 할당 변경 후 재검증

- WSL Debian의 테스트 작업 루트를 심볼릭 링크로 지정했을 때 Python은 성공했지만 Java에서 출력 상대 경로에 상위 경로 참조가 생겨 저장소 검증이 실패했다. 실행 디렉터리와 동일하게 작업 루트도 실제 경로로 해석해 상대 경로를 계산한다. 출력 파일의 심볼릭 링크와 저장소 밖으로 나가는 경로는 계속 거부한다.
- 일반 이벤트 테스트에서 주기 복구를 지연하는 설정이 Docker 컨테이너 정리까지 지연시켰다. Docker 통합 테스트와 복구 JVM에는 원래 복구 주기를 적용했다.
- 수정 후 같은 링크 경로에서 GPU 임대 25건, Python 실행 및 출력 검증 2건, Docker CPU·GPU 실행과 단일 JVM 복구 및 두 JVM 경합 3건이 통과했다. 두 JVM의 소유권 갱신 건수는 각각 1과 0이었다.
- 학습 파이프라인 강제 종료 시험도 재실행했다. 파이프라인 `2c13205e-bec5-4f0b-b95c-64565bb4ce50`에서 JVM 4016 종료 후 컨테이너 생존을 확인했다. JVM 4501로 인계해 CUDA 출력 5, 학습 성공, 임대 반납과 컨테이너 정리까지 확인했다. Debian 선별 검증 총 31건 통과, 실패·오류·건너뜀 0건.

### 2026-12-30 학습 파이프라인 JVM 강제 종료 검증

- WSL Debian, Java 21, H2 파일 DB(`WRITE_DELAY=0`), RTX 3060 Ti, 로컬 `image-ai/pytorch:torch251-cu124-v1` 조합으로 [TrainingPipelineCrashTest](../../../backend/src/test/java/com/imageaiplatform/training/TrainingPipelineCrashTest.java)를 실행했다. Debian 직접 통합이 꺼져 있어 테스트 전용 경로 변환과 Windows Docker CLI를 사용했다. 실제 JVM과 스케줄러는 Debian에서, 플러그인은 Linux 컨테이너에서 실행했다.
- 학습 API로 이미지와 라벨을 접수하고 A → B1 → B2 → B3 → C 순서로 이전 출력값에 1을 더하는 CUDA 테스트 플러그인을 실행했다. B2가 CUDA 텐서를 생성했고 B3가 WAITING인 상태에서 첫 JVM을 강제 종료했다. 컨테이너 생존을 확인하고 새 JVM의 자동 복구로 기존 Stage B 소유권이 이전된 뒤 B2의 실행을 계속했다.
- 1건 통과, 실패·오류·건너뜀 0건. 파이프라인 `cb0fc96a-ce46-45f4-87f0-0a089672409b`와 B2 시도 `1645c2de-e432-43cf-9f79-ee314089459d`가 유지됐다. 스테이지 3개, 실행 시도 5개, 프로세서 출력 5개, 출력에서 다음 입력으로 이어지는 연결 4개, GPU 반납 및 컨테이너 삭제 각 5개를 확인했다. 최종 출력은 5이며 파이프라인과 학습 이력이 모두 SUCCEEDED였다.
- 재실행은 Docker에서 접근할 수 있는 경로를 작업 폴더로 지정해 backend에서 `mvn test -Dtest=TrainingPipelineCrashTest -DdockerIT=true -DtrainingITDir=/path/to/shared/test-directory`로 수행한다. 이 시험은 JVM 장애 복구와 데이터 전달을 검증하며 모델 수렴이나 호스트 재부팅은 범위에 포함하지 않는다.

### 2026-12-27 구현 검증

- Windows Docker Desktop, Java 21, H2 테스트 DB에서 V57과 MyBatis 전환 후 관련 회귀 68건 중 66건 통과. 기본 실행에서 제외된 Docker 통합 2건은 별도 실행해 모두 통과했다.
- 사전 등록한 image-ai/pytorch:torch251-cu124-v1로 CPU와 GPU 각 2개 프로세서를 실행했다. CPU의 GPU 노출 0개, GPU의 노출 1개와 cuda:0 텐서 연산, 결과 전달, GPU 임대 반납 2건 및 컨테이너 4건 삭제 기록을 확인했다.
- 장기 부재·재발견과 종료 요청 유지 검증은 모의 데몬 또는 종료 증거를 사용했다. WSL 검증과 별도로 운영 서버의 실제 드라이버, 서비스 계정, 저장소 및 DB 조합은 배포 환경에서 확인해야 한다.
- WSL2 Debian의 Java 21에서 RTX 3060 Ti와 로컬 PyTorch 이미지를 사용했다. Debian의 Docker Desktop 통합이 꺼져 있어 테스트용 경로 변환을 거쳐 Windows Docker CLI로 Linux 컨테이너를 실행했다. 첫 검증에서 root 소유의 `exit.json`을 Java가 읽지 못하는 문제를 확인했고 UID·GID 전달로 해결했다. 수정 후 CPU·GPU 실행과 CUDA 연산, 단일 JVM 자동 복구, 두 JVM 복구 경합 통합 테스트 3건이 모두 통과했다(실패·오류·건너뜀 0건).
- `dockerConcurrentRecovery`는 GPU 실행 JVM을 강제 종료한 후 별도 JVM 두 개가 같은 H2 TCP DB에서 동일한 복구 후보를 읽도록 한다. 두 JVM의 주기 스케줄러는 모의 객체로 대체하고 동기화 지점에서 실제 `recover`를 호출한다. 소유권 갱신 건수는 각각 1과 0이며 한 JVM만 후속 작업을 수행한다. 시도 2건, GPU 임대 반납 2건, 컨테이너 삭제 2건, 최종 출력 1건을 검증한다.
- `dockerCrashRecovery`는 격리된 파일 H2 DB와 테스트 JVM 두 개를 순차 사용한다. 첫 GPU 프로세서가 컨테이너에 진입한 뒤 실행 JVM을 강제 종료한다. 기본 모드를 native로 바꾼 두 번째 JVM에서 동일 시도의 작업을 마치고 DB에 저장된 DOCKER 모드로 후속 노드까지 실행했다. 시도 2건, 임대 반납 2건, 컨테이너 삭제 2건과 스테이지 출력 1건을 확인했다.
- Docker CPU도 FINALIZING 단계에서 GPU와 같은 결과 등록 경로를 사용한다. 일시적인 DB 오류 또는 재시도 가능한 파일 입출력 오류가 발생하면 프로세서 풀에서 결과 등록만 재시도한다. CPU 출력 등록 시 일시적인 DB 오류를 한 번 주입해 두 노드가 시도 2건으로 완료됨을 확인했다. CPU 상태 조회 중 일시적인 DB 오류가 발생해도 기존 시도를 계속 감시한다.

통합 테스트는 Docker Desktop 또는 로컬 Linux Engine, NVIDIA GPU와 해당 로컬 이미지가 필요하다. backend 디렉터리에서 다음 명령으로 별도 실행한다.

```powershell
mvn test '-Dtest=StageExecutionTest#dockerCpuAndGpu+dockerCrashRecovery+dockerConcurrentRecovery' '-DdockerIT=true' '-Dapp.stage-execution.execution-mode=docker'
```
입력 아티팩트는 작업 폴더의 `inputs`로 복사하지 않는다. `request.json`에는 DB의 `root_key`와 `relative_path`로 검증한 원본 저장 경로를 기록하고, Docker는 아티팩트 루트를 `/artifacts/{rootKey}`에 읽기 전용으로 마운트한다. 실행 중 원본이 변경되거나 삭제되면 플러그인은 그 변경의 영향을 받는다. 공통 runtime 파일은 기존처럼 시도별 runtime 폴더에 복사한다.
