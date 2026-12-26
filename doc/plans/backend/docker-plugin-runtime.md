# 설계 제안: Docker 기반 Python 플러그인 실행환경

- 종류: 백엔드 설계 제안
- 상태: 이미지 경로 및 실행 그룹 정책 채택 · 나머지 검토 중 · 미구현
- 갱신일: 2026-12-26
- 작성일: 2026-12-25
- 담당: 백엔드 실행기
- 관련 문서: [Python 플러그인 계약](python-plugin-stage-design.md), [GPU 임대와 복구](gpu-lease-design.md), [실행 그룹 선택](../../decisions/ADR-104-execution-group-settings.md)

## 문제와 목표

플러그인마다 Python 버전과 CUDA 라이브러리 조합을 선택하고, 의존성이 같은 플러그인은 하나의 이미지를 공유한다. Java가 종료돼도 실행 중인 작업을 유지하고 새 JVM이 기존 시도를 찾아 완료할 수 있어야 한다.

## 범위와 제외 범위

Linux 호스트의 Java 백엔드와 DB 임대 절차를 유지하고 GPU 시도 하나에 독립 컨테이너 하나를 배정한다. 기존 systemd와 Windows Job 경로를 유지한다. 이미지 자동 빌드, 원격 Docker 호스트, GPU 메모리 분할은 범위에서 제외한다.

## 제안 설계

### 실행환경 선택과 CUDA 공유

[ADR-116](../../decisions/ADR-116-runtime-ref.md)에 따라 기존 `processor_version.runtime_ref`(필수, 최대 200자)를 재사용한다. Spring `app.stage-execution.execution-mode`가 `native`이면 `runtimes`의 같은 키로 Python 실행 파일을 찾는다. `docker`이면 [ADR-114](../../decisions/ADR-114-docker-image-root.md)에 따라 다음 값을 조합한다.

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
  --label attempt_id=<attempt_id> --label lease_id=<lease_id>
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

### 시작과 종료의 직렬화

1. **승인** — 기존 `STARTING` 준비를 마치고 그룹 ID, 실행 방식, 기한, 이미지 식별자와 코드 버전을 `RUNNING`과 함께 커밋한다. 커밋 전에는 컨테이너를 생성하지 않는다. 매핑 변경은 새 시도부터 적용한다.
2. **생성** — 행 잠금 밖에서 `docker create`만 수행한다. 이름으로 조회한 컨테이너의 라벨과 이미지 ID를 대조하고 동일 시도의 컨테이너 ID를 조건부로 기록한다. 생성 응답이 유실되면 이름으로 재조회한다. 이름 충돌만으로 기존 컨테이너를 시작하거나 삭제하지 않는다.
3. **시작** — [GPU 임대 규칙](gpu-lease-design.md)의 잠금 순서에 따라 동일 임대 행을 `FOR UPDATE`로 잠근다. 최신 시도·소유자·버전·그룹·컨테이너 ID 일치, 미반납, `RUNNING`, 종료 요청 없음, DB 현재 시각이 기한 이전임을 확인한다. 최초 실행기만 미시작 `created` 상태에서 ID로 `docker start`를 호출한다. 잠금은 시작 응답 처리까지 유지하고 작업 완료를 기다리지 않는다. 검사 실패 시 시작하지 않는다.
4. **종료 선점** — 실행기와 스케줄러는 동일 DB 기한을 사용한다. 종료 측도 같은 임대 행을 잠그고 대상과 상태를 재검사한 뒤 종료 요청과 임대 `CLEANING`을 커밋해 신규 시작을 차단한다. 시작이 먼저 잠갔다면 그 결과를 재조회하고, 종료가 먼저라면 뒤늦은 시작은 거부된다. 종료 유예 대기 중 DB 잠금을 유지하지 않는다.
5. **정리** — 기존 시작권을 닫고 실제 상태를 재조회한다. 시간 초과 시 실행 중이면 `docker stop`에 Spring 종료 유예시간을 적용한다. 미시작 또는 강제 정리가 필요한 컨테이너는 식별자를 검증한 뒤 `docker rm -f <container_id>`로 제거하고 삭제를 확인한다. 뒤늦게 생성된 미시작 컨테이너도 동일하게 정리한다. 반납 후 재생성이나 이름 기반 시작은 금지한다.
6. **반납** — 실행 종료, 미처리 시작 가능성 해소, 기존 GPU 사용 종료 조건을 모두 확인한다. 동일 행을 다시 잠그고 상태와 버전을 재검사해 한 번만 반납한다. 정상 종료는 기존 규칙대로 `FINALIZING` 전환과 임대 `RELEASED`를 한 트랜잭션에 처리한다. 실패·시간 초과는 해당 종료 사유를 보존한다.

### JVM 장애와 응답 유실 복구

DB 잠금은 Docker 요청을 롤백하지 못한다. 시작 응답이나 커밋 결과가 불명확하면 같은 시도를 다시 시작하지 않는다. 특히 `docker start`는 종료된 컨테이너도 재실행할 수 있다. 자동 재시작과 자동 삭제를 끄고 최초 JVM 종료만으로 실행 중인 컨테이너를 중단하지 않는다.

| 관찰 결과 | 실행기·스케줄러 처리 |
|---|---|
| `running` | 기존 실행을 감시한다. 기한 만료 또는 종료 요청 시 종료 절차로 진행한다. |
| `created` 또는 미발견 | 단일 조회로 반납하지 않는다. 기존 미시작 복구 조건을 충족하면 잠금 아래 시작을 차단하고 재조회한다. 생성된 대상은 삭제하고 지연된 시작이 불가능한지 확인한다. |
| `exited` | 재시작하지 않는다. 호스트 종료 증거를 확인한다. 정상 경로에서는 DB 처리 후 해당 컨테이너를 삭제한다. |
| 데몬 장애, 식별자 불일치, 시작·삭제 결과 불명 | 임대를 유지하고 재조회한다. 다른 시도의 컨테이너는 건드리지 않는다. |

호스트의 `exit.json`이 최종 누락되면 실패 처리한다. 성공 시 `result.json`과 출력 파일을 대조하고 기존 후처리에서 누락된 연결만 확정한다. 반납 이후 복구도 동일하며 GPU를 다시 임대하지 않는다.

Linux에서 GPU 사용 PID는 `nvidia-smi`와 `docker top` 또는 `/proc/<pid>/cgroup`을 대조해 추적한다. 독립 PID namespace를 사용하고 호스트 PID 공유는 금지한다. CUDA 초기화 전 자식은 GPU 목록에 없을 수 있고 컨테이너 종료 뒤에도 GPU 자원 해제가 지연될 수 있다. PID 목록만으로 반납하지 않는다. WSL2에서는 GPU 프로세스 조회가 제한될 수 있다.

## 대안과 장단점

- 호스트 CUDA 전체를 마운트하면 이미지 용량을 줄일 수 있으나 호스트 업데이트가 기존 환경에 영향을 준다.
- 플러그인까지 이미지에 포함하면 단일 다이제스트로 코드를 고정할 수 있다. 코드 변경 시 이미지 재배포가 필요하다.
- 실행환경만 이미지로 관리하면 여러 플러그인이 공유하기 쉽다. 재현성을 위해 마운트하는 코드 버전도 별도로 보존해야 한다. 이 방식을 우선 검토한다.

## 보안·운영

Docker 제어 권한은 신뢰된 실행기로 제한한다. 플러그인에 Docker 소켓을 노출하지 않는다. 요청자가 임의 이미지나 호스트 경로를 지정할 수 없도록 한다. 비특권 사용자로 실행하고 작업 폴더의 파일 소유권과 Java의 읽기 권한을 확인한다.

## 구현 및 검증 계획

1. 같은 이미지에서 서로 다른 플러그인 두 개와 하위 디렉터리 진입점을 실행하고, 다른 이미지에서 Python 버전 변경을 확인한다.
2. 임대한 GPU만 노출되는지 확인하고 컨테이너 삭제 후 원본 출력 조회와 보호 복사, 후속 입력 복사를 검증한다.
3. 시작 전후 JVM 종료, Docker 조회 장애, 시간 초과, 반납 후 결과 복구에서 중복 실행과 조기 반납이 없는지 확인한다.

4. 생성 지연, 시작과 종료 양쪽 잠금 순서, 시작 응답 유실, 삭제 중 JVM 장애를 재현해 재시작과 이중 반납이 없는지 확인한다.
5. 이미지 누락 시 외부 다운로드가 없는지, GPU 초기화 전 자식까지 종료되는지 확인한다.

## 결정 및 결과

이미지 매핑 컬럼은 `processor_version.runtime_ref`로 확정했다. Docker CLI와 Engine API 중 구현 수단, 이미지 내부 Python 경로 지정 방식과 시도별 복구 정보의 저장 구조는 미정이다. Docker 실행 검증은 수행하지 않았다.
