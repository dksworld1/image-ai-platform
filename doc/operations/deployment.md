# 배포 및 서버 설정 운영

[Blue-Green 무중단 배포 설계](../plans/blue-green-deployment.md)는 검토 중입니다. 내부 Drain API와 자동 전환 절차는 아직 제공하지 않습니다.

## 학습 장치 선택

앱 DB에 V54와 V55를 적용하고 백엔드와 프런트엔드를 배포합니다. PyTorch 샘플은 등록 시 매니페스트의 `gpuRequired: true`를 기본값으로 사용합니다. 기존 등록 버전은 매니페스트 파일 수정만으로 바뀌지 않습니다. 전체 실행에 선택한 정책을 각 스테이지에 전달합니다. 각 프로세서가 `device` 매개변수를 선언하면 선택에 따라 `cuda` 또는 `cpu`를 전달합니다. GPU를 선택해도 CPU 전용 알고리즘 자체는 가속되지 않습니다.

[로컬 이미지 목록](../../backend/script/docker/images.json)의 `image-ai/pytorch-sklearn:torch251-cu124-v1`은 [빌드 스크립트](../../backend/script/docker/build-pytorch-sklearn.ps1)로 생성합니다. RTX 3060 Ti에서 scikit-learn 분류와 PyTorch CUDA 연산을 확인했습니다. 베이스의 ninja 플랫폼 경고는 그대로 남아 있습니다.

## Docker 이미지 등록과 DB 이관 절차

실행 호스트에 운영자가 이미지를 미리 등록합니다. 개발·운영 모두 이미지 파일을 전달해 `docker load`로 등록하며 Nexus에서 이미지를 내려받지 않습니다. [이미지 빌드와 사전 배포](../plans/backend/docker-plugin-runtime.md#이미지-빌드와-사전-배포)에 따라 로컬 이미지 이름과 GPU 지원 여부를 확인합니다.

[ADR-114](../decisions/ADR-114-docker-image-root.md)에 따라 `application.yaml`의 `app.stage-execution.docker.image-root`에 로컬 이미지 이름의 공통 접두사(예: `image-ai`)를 지정하고 환경별 차이만 프로파일에서 재정의합니다. [조합 예시](../plans/backend/docker-plugin-runtime.md)를 참고하세요. 기본 모드는 native이며 Docker 사용 시 백엔드 계정에 로컬 Docker CLI 및 엔진 접근 권한이 필요합니다.

Linux에서 백엔드는 비루트 서비스 계정으로 실행합니다. `app.stage-execution.docker.os.user`와 `os.group`을 서비스 계정의 UID와 기본 GID에 맞춥니다. 기본값은 각각 `"1000"`입니다. 실행기는 기동 시 두 값을 조합해 Linux의 `docker create --user 1000:1000`에 사용합니다. 이름을 지정하면 Docker가 이미지 안에서 해당 사용자와 그룹을 찾으므로 모든 대상 이미지에서 같은 UID와 GID로 등록된 이름을 사용합니다. 사용자 `root`와 UID 0은 허용하지 않습니다. Windows에서는 이미지의 기본 계정을 유지합니다. 해당 계정으로 플러그인과 공통 실행기 파일을 읽고 작업 디렉터리에 쓸 수 있어야 합니다. 이미지의 Python과 패키지도 이 사용자로 실행 가능해야 합니다. 복구 JVM도 같은 UID로 실행해 소유자만 읽을 수 있는 `exit.json`을 확인할 수 있게 합니다.

### 배포 단위와 역할

| 담당 | 준비할 항목 |
|---|---|
| 운영팀 | 플랫폼 베이스 이미지 tar, 정확한 이름·태그와 이미지 ID, 대상 아키텍처, GPU 드라이버 요건, 파일 SHA-256 |
| 플러그인 개발팀 | 베이스를 그대로 쓰거나 상속해 만든 최종 이미지 tar, 별도 플러그인 소스, 프로세서 버전 ID별 상대 이미지 이름과 코드 버전, 검증 결과 |
| 배포 담당 | 호스트별 이미지 등록·검증, 소스 배치, Spring 루트와 DB 매핑 일치 확인, 활성화 및 롤백 |

같은 실행환경을 여러 프로세서가 공유할 수 있습니다. 코드만 바뀌면 같은 이미지를 재사용합니다. 이미지 내용이 바뀌면 새 태그를 발급하고 기존 태그를 덮어쓰지 않습니다.

### 1. 로컬 개발과 배포본 빌드

운영팀이 제공한 파일의 SHA-256을 전달받은 값과 비교합니다. Linux에서는 `sha256sum`, PowerShell에서는 `Get-FileHash`를 사용합니다. 아래 예시는 Linux 컨테이너용이며 Windows에서는 WSL2 기반 Docker 환경을 사용합니다.

```bash
docker load -i pytorch-base.tar
docker image inspect image-ai/pytorch:py311-cu124-v1 --format '{{.Os}}/{{.Architecture}} {{.Id}}'
```

베이스만 필요하면 DB 상대 참조는 `pytorch:py311-cu124-v1`이며 해당 tar가 최종 배포본입니다. 추가 패키지가 필요하면 [파생 이미지 예시](../plans/backend/docker-plugin-runtime.md#이미지-빌드와-사전-배포)의 FROM과 로드한 이름을 일치시킵니다. 로컬 Docker Engine의 이미지를 볼 수 있는 빌더에서 실행합니다. 베이스가 없으면 빌드를 중단합니다.

```bash
docker build --pull=false --secret id=pip_conf,src=./pip.conf -t image-ai/vision/yolo:v1 .
docker run --rm --pull=never --entrypoint python image-ai/vision/yolo:v1 -m pip check
docker image inspect image-ai/vision/yolo:v1 --format '{{.Os}}/{{.Architecture}} {{.Id}}'
docker save -o yolo-v1.tar image-ai/vision/yolo:v1
```

빌드 시에만 Nexus PyPI를 사용할 수 있습니다. `--pull=false`만으로 빌더의 모든 외부 접근이 차단되지는 않습니다. 이미지 다운로드가 금지된 빌드 환경에서는 레지스트리 통신도 차단합니다. 검증된 최종 tar의 체크섬과 이미지 ID를 각각 기록합니다. 로컬 DB에는 아래 3절의 local seed로 테스트 버전을 연결합니다.

### 2. 운영 호스트에 사전 등록

신규 작업 접수를 중지하고 기존 작업 종료를 확인합니다. 각 실행 호스트로 같은 최종 tar를 전달하고 체크섬을 확인합니다. 파생 이미지 tar에는 부모 레이어가 포함되므로 운영 서버에서 베이스를 따로 로드하거나 재빌드할 필요가 없습니다. 같은 태그가 다른 ID로 이미 등록돼 있다면 덮어쓰지 말고 배포를 중단합니다.

```bash
docker load -i yolo-v1.tar
docker image inspect image-ai/vision/yolo:v1 --format '{{.Os}}/{{.Architecture}} {{.Id}}'
docker run --rm --pull=never --gpus device=GPU-여기에실제UUID --entrypoint python image-ai/vision/yolo:v1 -c "import torch; assert torch.cuda.is_available(); print(torch.ones(1, device='cuda:0').item())"
```

마지막 명령은 사용 중인 작업이 없는 검증용 GPU의 UUID로 치환합니다. `--rm`은 일회성 점검에만 사용합니다. 이미지 ID와 아키텍처를 대조하고 별도 플러그인 소스와 공통 실행기를 배치합니다. 한 호스트라도 준비되지 않으면 해당 버전을 활성화하지 않습니다.

### 3. DB 마이그레이션과 버전 연결

[ADR-116](../decisions/ADR-116-runtime-ref.md)에 따라 V33의 필수 `processor_version.runtime_ref`(최대 200자)를 재사용합니다. `execution_type='PYTHON_SCRIPT'`는 유지합니다. 아래는 Docker 설정 예시입니다.

```yaml
app:
  stage-execution:
    execution-mode: docker
    docker:
      image-root: image-ai
      python: python
      os:
        user: "1000"
        group: "1000"
```

[ADR-122](../decisions/ADR-122-execution-mode-cleanup.md)에 따라 설정 변경이 새 파이프라인에만 적용됩니다. 기존 실행의 후속 단계가 끝날 때까지 원래 런타임과 이미지를 유지합니다. GPU 반납 후에도 미정리 컨테이너가 남을 수 있으므로 모드 전환 후 Docker 접근을 중단하기 전에 CPU·GPU 양쪽의 정리 완료를 확인합니다.

[ADR-124](../decisions/ADR-124-container-absence.md)의 장기 미발견 기본값은 `app.stage-execution.docker.cleanup` 아래 `absence-confirmation-duration: 24h`와 `absence-confirmation-count: 3`입니다. 두 조건과 최종 부재 확인이 모두 필요합니다. 데몬 장애나 대상 불일치가 계속되면 연결 대상과 권한을 점검합니다. ABSENT_CONFIRMED는 실제 삭제 시각을 보증하지 않습니다.

종료된 Docker 시도의 미발견 재확인 간격은 `application.yaml`의 다음 목록에서 조정합니다. 외부 YAML에서 변경할 때는 목록 전체를 지정합니다.

```yaml
app:
  stage-execution:
    docker:
      cleanup:
        absence-rechecks:
          - { after: 0s, interval: 5s }
          - { after: 1m, interval: 30s }
          - { after: 10m, interval: 5m }
          - { after: 1h, interval: 30m }
```

`after`는 최초 미발견 이후 경과 시간입니다. 0초부터 오름차순으로 지정합니다. 각 구간의 `interval`은 마지막 확인부터 다음 확인까지의 최소 간격이며 1ms 이상이어야 합니다. 예를 들어 처음 미발견된 지 6시간이 지났다면 마지막 확인 후 30분 이상 지난 첫 복구 주기에 재검사합니다. 실제 간격은 `recovery-interval`보다 짧을 수 없습니다. 부재 확정 기한을 처음 넘기면 긴 간격을 기다리지 않고 복구 주기 기준으로 확인합니다.

이 설정은 실행 중인 작업 감시, GPU 임대 반납, 부재 확정 후 지연 생성된 컨테이너의 관리 라벨 대조에는 적용되지 않습니다. 기존 미발견 기록은 그대로 사용하며 스키마 변경은 필요 없습니다.

[ADR-125](../decisions/ADR-125-runtime-recovery.md) 적용 후에는 Docker 연결 대상 변경이나 재설치 전에 기존 데몬에서 실행과 정리가 끝났는지 확인합니다. 저장한 데몬 ID가 다르면 자동 삭제와 부재 확정이 중단됩니다. 기존 ID를 새 값으로 덮어쓰지 말고 원래 연결 대상과 잔존 작업을 확인합니다.

1. **최초 도입** — 운영 DB를 백업하고 활성 스테이지·프로세서 버전 연결을 기록합니다. 이미지 매핑용 DDL은 필요 없습니다. 실행 모드와 컨테이너 정리 기록용 V57을 적용하고 도입 전 파이프라인의 모드는 NATIVE로 이관합니다.
2. **매핑** — Docker용 버전을 등록할 때 `runtimeRef`에 `vision/yolo:v1`을 전달합니다. DB의 `runtime_ref`와 루트를 조합한 `image-ai/vision/yolo:v1`이 로컬에 없으면 실행을 거부합니다. 같은 버전을 `native`에서도 사용하려면 `app.stage-execution.runtimes`에 `vision/yolo:v1`을 키로 Python 실행 파일을 연결합니다.
3. **로컬** — 기존 `local-python` 버전을 보존합니다. `application-local.yaml`에서 추가하는 `db/seed/app/local/`의 멱등 seed로 Docker 테스트용 새 버전과 스테이지 연결을 등록합니다. 빈 DB와 기존 DB에서 모두 확인합니다.
4. **운영** — 기본 설정은 `db/migration/app/`과 `db/seed/app/common/`만 읽습니다. 모든 환경에 존재하는 공통 버전만 공통 seed로 연결합니다. 운영 전용 버전의 DML은 별도 운영 seed 경로와 해당 프로파일의 Flyway 위치를 먼저 정의한 후 적용합니다. 현재 운영 전용 경로는 기본 로딩 대상이 아닙니다. 로컬 샘플 ID를 운영에 복사하지 않습니다.
5. **순서** — Flyway 버전 스크립트는 번호순, 반복 seed는 그 뒤에 실행됩니다. 반복 seed가 만드는 버전을 앞선 버전 스크립트에서 갱신하지 않습니다. DB별로 한 번 이관하고 대상 ID·매핑 건수·기존 네이티브 행 보존을 검증합니다. 호스트마다 반복하는 작업은 이미지 등록입니다.
6. **후속 배포** — 구조 변경이 없으면 추가 DDL은 필요 없습니다. 새 프로세서 버전에 새 상대 참조를 등록하고 해당 버전을 사용하는 스테이지 연결을 전환합니다. 기존 발행 버전과 과거 시도는 그대로 둡니다.

### 4. 개통과 롤백

모든 호스트에서 조합한 이름의 이미지 ID가 배포 기록과 일치하는지 확인합니다. 대표 작업으로 GPU 선택, 외부 소스·입력 마운트, 종료 기록, 결과 등록과 임대 반납을 검증한 뒤 접수를 재개합니다. 검증 실패 시 신규 접수를 막고 이전 스테이지 버전과 실행기 설정으로 복귀합니다. 실행 중인 시도의 이미지와 코드는 유지합니다. 이미 적용한 Flyway 파일을 수정하거나 이력 행을 삭제하지 않습니다. 데이터 보정이 필요하면 후속 이관으로 처리합니다.

## 최초 데이터셋 편집본 — 2026-12-15

[app V42](database-migration.md#최초-데이터셋-편집본-v42--2026-12-15)를 적용하고 서버와 프런트를 함께 배포합니다. 이전 서버는 기준 버전 없는 편집본을 조회하지 못합니다.

## 7일 고정 로그인 세션 — 2026-12-15

app DB의 V40 다음에 V41__create_auth_refresh_token.sql을 적용하고 프런트와 서버를 함께 배포합니다. 별도 seed는 없습니다. 기존 로그인은 액세스 토큰 만료 후 다시 로그인해야 자동 갱신됩니다.

application.yaml의 app.auth.refresh-token-ttl은 P7D, app.auth.jwt.access-token-ttl은 PT15M입니다. app.auth.secure-cookie 기본값은 true이며 local만 HTTP 개발용으로 false입니다. 운영에서는 HTTPS의 동일 출처로 /api를 프록시하고 Cookie·Set-Cookie·X-Session-Id를 전달합니다. [인증 계약](../api/api.md#인증)을 따릅니다.

## 로컬 백엔드 재실행 확인 — 2026-11-13

로컬 백엔드와 프런트엔드의 시작·재시작은 사용자가 명시적으로 지시한 경우에만 수행합니다. 소스·설정·문서 변경 후 자동 재시작하지 않습니다. 백엔드 재시작을 지시받으면 설정된 포트의 기존 바인딩을 정리하고 bin/start-local-backend.ps1을 숨김 창으로 실행합니다. 포트·Java 경로는 bin/local.settings.ps1을 사용하고 GET /api/health의 정상 응답을 확인합니다. 프런트엔드 시작·재시작도 명시적 지시가 있을 때 bin/start-local-frontend.ps1을 사용해 응답을 확인합니다.

이번 실행 직전에는 8080 리스닝 프로세스가 없었습니다. 스크립트 실행 후 Tomcat 8080 기동과 GET /api/health의 HTTP 200·{"status":"UP"} 응답을 확인했습니다. app Flyway 로그는 현재 버전 22가 최신이며 추가 마이그레이션이 없음을 확인했습니다. 이는 앞선 작업 기록의 서버 미재시작 상태 이후 실제 수행 기록입니다. 이 API는 애플리케이션 HTTP 응답 확인용이며 DB·저장소 전체 정상 여부를 보장하지 않습니다.

## 이미지 설명·일괄 저장 배포 — 2026-11-13

app V22 DDL을 적용하는 서버와 파일별 설명·목록 편집 프런트를 함께 배포합니다. 업로드 multipart의 선택 description 필드와 설명 일괄 PATCH API를 추가했으며 기존 image:update 권한을 재사용합니다. 실행 설정·역할 자동 부여 변경은 없습니다. 설명과 이력은 같은 트랜잭션이며 일괄 실패 시 전부 롤백합니다. 원본 파일·버전은 바꾸지 않습니다. 기존 DB·이력의 설명은 NULL이고 새 이력부터 설명을 기록합니다. 실제 사용자 DB 적용·서버 재시작은 하지 않았습니다.

## 개별 이미지 선택 삭제 — 2026-11-13

서버 DELETE API와 이미지 목록 체크박스·선택 삭제 UI를 함께 배포합니다. 기존 V20·V21·dataset:image:delete 권한을 사용하므로 새 DDL·권한 등록은 없습니다. 역할에 image delete가 있어도 대상 공간 활성 멤버십·공간 운영자/데이터셋 생성자 조건이 필요합니다. 서버 설정 변경·실제 사용자 DB 적용·서버 재시작은 하지 않았습니다. 삭제 표시된 행·원본·썸네일·이력은 계속 보관하므로 일반 목록에 없다는 이유로 파일을 정리하지 않습니다. [API](../api/api.md#delete-apidatasetsdatasetidimagesimageid)를 따릅니다.

## 이미지 권한 분리 배포 — 2026-11-13

이미지 조회·수정의 권한 코드가 변경되어 서버·프런트와 수정된 common/local 반복 seed를 함께 배포합니다. [seed 적용](database-migration.md#이미지-기능-권한-분리-seed--2026-11-13)을 따릅니다. 기존 dataset:item:read와 dataset:image:upload만 가진 운영 역할에 read·update가 자동 부여되지는 않습니다. 해당 사용자에게 허용할 이미지 read·upload·update·delete를 역할별로 명시해야 합니다. local admin에는 네 권한을 자동 연결합니다. 이미지 관리 화면은 별도 image-targets API를 사용하므로 기존 프런트와 서버를 함께 갱신합니다.

데이터셋 삭제는 dataset:item:delete와 기존 대상 조건을 유지합니다. 개별 이미지 삭제는 아직 제공하지 않습니다. 새 실행 설정·외부 비밀값은 없으며 실제 사용자 DB 적용·서버 재시작은 하지 않았습니다.

## 이미지 버전 보존·원본 확인 — 2026-11-13

이미지 수정 업로드·이력 저장·원본 확인 API는 app V20 DDL과 공통 seed V21을 전제로 합니다. 기존 migration/common 위치를 유지하고 버전 순서대로 적용합니다. [적용 내역](database-migration.md#이미지-버전작업-이력-v20공통-v21--2026-11-13)을 확인합니다. 실제 사용자 DB 적용·서버 재시작은 하지 않았습니다.

수정 업로드는 저장 파일 자체를 덮어쓰지 않고 새 UUID 파일·썸네일을 만들며 이전 파일을 보관합니다. 이전 파일을 현재 목록에 없다는 이유로 지우면 버전 보존이 깨지므로 전체 이미지 디렉터리와 dataset_image·dataset_image_history를 함께 백업합니다. 데이터셋 삭제 시에도 실제 파일과 이력은 남습니다. DB 보존량·디스크 사용량은 버전 수에 따라 증가하며 자동 정리·이력 보존 기간·복원 기능은 이번 범위에 없습니다.

원본·썸네일 조회는 인증된 API로만 제공하고 저장 루트를 웹 정적 디렉터리로 노출하지 않습니다. 원본 응답은 mediaType과 no-store를 사용합니다. 파일·신규 메타데이터·이력 중 실패하면 기존 상태로 롤백하고 이번 요청이 작성한 파일만 정리합니다. 직접 SQL로 변경·삭제한 자료에는 서비스 이벤트가 생성되지 않습니다. 운영 정리가 필요하면 기존 이력·버전과의 관계를 검토해야 합니다.

## 이미지 업로드 저장소 — 2026-11-12

app V18을 기존 마이그레이션 활성화·DDL/common 위치 설정으로 적용합니다. common 반복 R__04_image_permissions.sql은 dataset:image:upload를 등록하고 local의 R__local_image_permissions.sql은 기존 admin 역할에만 부여합니다. 실행 순서는 버전 마이그레이션 → 공통 반복 01~04 → local app → local image permissions → local workspace입니다. 운영 역할은 자동 부여하지 않습니다.

이미지 저장·용량과 multipart 설정은 application.yaml에 직접 작성하며 별도 YAML import를 사용하지 않습니다. DB 접속 YAML import만 기존 방식을 유지합니다. 프로파일별 차이는 application-{profile}.yaml에서 재정의합니다. 다음 값은 외부 YAML로 덮어쓸 수 있으며 환경 변수·시작 스크립트에서 중복 설정하지 않습니다.

```yaml
app:
  storage:
    images:
      directory: /srv/image-ai/images
      max-file-size: 10MB
      thumbnail-max-edge: 256
spring:
  servlet:
    multipart:
      max-request-size: 11MB
```

기본 directory는 backend 실행 디렉터리 기준 `./data/images`입니다. 서비스 계정에 저장·조회·실패 정리 권한이 있어야 합니다. 디렉터리는 업로드 시 생성하며 실제 파일명은 UUID.형식확장자입니다. DB storage_path는 상대 경로이므로 루트를 바꿀 때 기존 파일도 새 루트로 함께 이동해야 합니다. DB와 이미지 디렉터리를 함께 백업해야 원본명·파일 관계를 복원할 수 있습니다.

2026-11-13: V19로 nullable thumbnail_path와 UNIQUE를 추가합니다. 신규 업로드는 같은 루트에 UUID-thumbnail.png를 저장하므로 원본과 썸네일을 모두 백업·이동합니다. application.yaml의 thumbnail-max-edge는 양의 픽셀 수이며 기본 256입니다. 변경값은 이후 업로드에만 적용하고 기존 이미지의 썸네일을 자동 생성·재생성하지 않습니다. 원본·썸네일 파일 작성 또는 DB 등록 실패 시 작성 파일을 롤백 정리합니다. 실제 사용자 DB 적용·서버 재시작은 수행하지 않았습니다.

파일당 최대 용량은 app.storage.images.max-file-size 한 값으로 서비스와 spring.servlet.multipart.max-file-size를 맞춥니다. 요청 전체 제한에는 multipart 부가 데이터가 포함되므로 파일당 용량을 늘릴 때 max-request-size도 여유 있게 조정해야 합니다. 허용 형식 4종·최대 4천만 화소는 현재 코드 정책이며 설정화 후보는 agent-suggestions에서 별도로 검토합니다.

업로드 DB 실패 시 rollback 콜백이 작성 파일을 제거합니다. 정리 실패는 서버 로그에서 확인하며 별도 재시도 배치는 없습니다. 프로세스 중단이나 데이터셋 삭제 후 남은 실제 파일의 배치 정리는 후속 작업입니다. 데이터셋 삭제 시 메타데이터는 FK CASCADE로 제거하며 파일 삭제는 하지 않습니다. DB·파일 시스템이 하나의 분산 트랜잭션으로 묶인 것은 아닙니다.

이번 작업은 격리된 메모리 DB·target 테스트 폴더에서 업로드·원본명 중복·권한·DB 실패 파일 정리와 local 권한 연결을 검증했습니다. 실제 사용자 DB 적용·서버 재시작·운영 저장소 접근은 하지 않았습니다. 프런트 업로드 구현은 사용자 요청으로 취소했으며 기존 화면으로 다시 빌드했습니다.

## 데이터셋 삭제 백엔드 배포 — 2026-11-11

DELETE /api/datasets/{datasetId}를 추가했습니다. 신규 DDL·API 입력 화면은 없습니다. 기존 dataset:item:delete 권한을 사용하며 local 공간 seed 체크섬 변경 시 admin 역할에 삭제 기능 권한도 명시적으로 연결합니다. 생성자·공간 관리자 모두 삭제 기능 권한과 해당 공간의 ACTIVE 멤버십을 충족해야 합니다. 운영의 일반 사용자·관리자 역할에 대한 자동 권한 부여는 하지 않습니다. 운영에서 사용할 역할에는 기존 RBAC 방식으로 해당 권한을 부여해야 합니다.

실제 DB 삭제·마이그레이션 적용·사용자 서버 재시작은 하지 않았습니다. 관련 삭제 테스트 2개와 local seed 테스트 1개만 메모리 DB에서 실행해 통과했습니다. UI·이미지·배치는 이번 배포 범위가 아닙니다. [삭제 API 계약](../api/api.md#데이터셋-삭제)을 따릅니다.

## local 미귀속 데이터의 공통 공간 배정 — 2026-11-11

local에서는 V16 후 일회성 V17 DML이 workspace_id NULL인 데이터셋만 첫 번째 공통 공간으로 배정합니다. 기존 공간이 지정된 데이터는 이동하지 않습니다. [V17 조건과 실행 순서](database-migration.md#local-미귀속-데이터-이관-v17--2026-11-11)를 따릅니다. 기존 local DB에 admin 계정 또는 대상 공통 공간이 준비되어 있어야 하며, 미귀속 데이터만 있는 상태에서 둘 다 없는 환경을 임의 사용자 소유로 추정하지 않습니다. 실제 DB 적용·서버 재시작은 이번 작업에서 수행하지 않았습니다.

## 공간별 독립 데이터셋 배포 — 2026-11-11

현재 생성은 다중 공간 공유 대신 공간마다 다른 dataset_id를 발급합니다. app DB 백업 후 app DDL·common 위치를 모두 포함해 V14→V15→V16을 적용하고 프런트·백엔드를 함께 배포합니다. 생성 요청 workspaceIds는 유지하지만 응답은 단일 객체에서 각 workspaceId의 독립 데이터셋 배열로 바뀝니다. 이전 클라이언트는 호환되지 않습니다. [SQL 이관](database-migration.md#공간별-독립-데이터셋-v14v15v16--2026-11-11)을 따르며 과거 스크립트 repair는 하지 않습니다.

관리 화면·상세·수정·삭제는 후속입니다. 현재 실제 DB 적용·서버 재시작은 하지 않았습니다. 아래 공유 생성 배포 설명은 이전 계약 이력입니다.

## 데이터셋 목록·다중 공간 생성 배포 — 2026-11-11

app DB 백업 후 기존 설정의 app DDL·common seed를 모두 포함하여 V11→V12→V13을 적용합니다. [이관 순서](database-migration.md#다중-공간-데이터셋-v11v12v13--2026-11-11)를 따르며 기존 스크립트 repair는 필요하지 않습니다. 새 생성 API는 workspaceIds를 필수로 요구하므로 새 프런트·백엔드를 함께 배포합니다. 이전 클라이언트의 공간 없는 생성은 400이며 과거 미귀속 데이터는 목록에서 제외합니다.

local 공간 seed가 재실행되어 admin 소유의 두 번째 공통 공간을 추가합니다. 이미 초기화된 local DB에서도 목록·생성이 가능하도록 해당 seed가 admin 역할에 dataset:item:read·dataset:item:create를 명시적으로 연결합니다. 기존 연결·감사 값은 보존하며 운영 역할에는 자동 부여하지 않습니다. 서비스는 역할 이름으로 우회하지 않고 이 기능 권한을 검사합니다.

프런트 `/datasets`, `/datasets/new` 직접 접근은 index.html fallback을 유지합니다. 생성은 다중 공간 선택, 목록은 가입 공간 통합 조회입니다. 가입·공간 관리·상세·수정·삭제 화면은 후속입니다. 이전 서버로 단순 복귀해 공간 없는 생성을 재개하지 않도록 합니다. 실제 local·운영 DB 적용·서버 재시작은 이번 작업에서 하지 않았습니다.

## local H2 웹 콘솔 — 2026-11-11

local 프로파일의 기존 `spring.h2.console.enabled: true`, `path: /h2-console` 설정을 사용합니다. Spring Boot 4의 콘솔 자동 구성을 제공하는 `spring-boot-h2console` 의존성을 추가했습니다. local 전용 보안 필터 체인은 콘솔 경로에만 SAMEORIGIN 프레임과 콘솔 폼 요청을 허용하며 일반 API의 기존 보안 체인은 유지합니다. 별도 콘솔 서버·포트는 만들지 않습니다. [Spring Boot 공식 H2 콘솔 안내](https://docs.spring.io/spring-boot/reference/data/sql.html#data.sql.h2-web-console)를 참고합니다.

백엔드를 새 코드로 재시작한 뒤 기본 주소 `http://localhost:8080/h2-console/`로 접속합니다. 포트를 변경한 환경은 `bin/local.settings.ps1`의 BackendPort를 사용합니다. JDBC URL은 콘솔 기본 예시 대신 접속할 데이터소스의 실제 값을 입력합니다. backend 디렉터리에서 실행한 기본 local app DB는 다음과 같습니다.

| 항목 | 기본 local 값 |
|---|---|
| Driver Class | `org.h2.Driver` |
| JDBC URL | `jdbc:h2:file:./data/image-ai-app;DB_CLOSE_ON_EXIT=FALSE` |
| User Name | `sa` |
| Password | 빈 값 |

외부 YAML로 연결 설정을 바꿨다면 해당 실제 설정을 사용합니다. 콘솔은 앱 로그인 admin 계정이 아닌 DB 접속 정보로 로그인합니다. 다른 데이터소스는 각각의 `datasource.<이름>.url`을 사용합니다. 콘솔 활성화 설정과 전용 보안 체인은 local에 한정되며 외부 접속 허용 설정은 추가하지 않았습니다.

검증은 메모리 DB·임의 테스트 포트에서 `mvn test "-Dtest=H2ConsoleTest"` 1개만 실행해 통과했습니다. 콘솔 HTTP 200·HTML·SAMEORIGIN과 일반 헬스 경로의 DENY 헤더를 확인했습니다. 실제 local DB 연결·사용자 서버 재시작은 하지 않았습니다.

## 워크스페이스 기반 스키마 배포 — 2026-11-11

기존 app Flyway 활성화·위치 설정으로 V10을 적용하면 workspace·workspace_member와 dataset의 nullable 공간 FK가 추가됩니다. 과거 SQL·YAML은 변경하지 않았고 repair는 필요하지 않습니다. local에서만 admin 초기 데이터 다음에 공통 워크스페이스와 admin의 소유자·ADMIN 멤버십을 등록합니다. 재실행은 기존 공간·멤버십·감사 정보를 보존합니다. [SQL 순서와 전환 제약](database-migration.md#워크스페이스-v10local-초기-공간--2026-11-11)을 따릅니다.

이 배포는 스키마 기반만 추가합니다. 관리 화면·가입 승인·서비스 접근 검사·기존 데이터 귀속·공간 필수값 전환은 후속 작업이며 기존 데이터셋 생성 API의 동작은 유지합니다. 실제 로컬·운영 DB에 적용하거나 서버를 재시작하지 않았습니다. 격리된 테스트 DB에서 관련 테스트 3개를 통과했습니다.

## 데이터셋 권한 카탈로그 배포 — 2026-11-10

새 공통 반복 seed `db/seed/app/common/R__03_dataset_permissions.sql`을 추가했습니다. 기존 app 마이그레이션 활성화·위치 설정에서 `classpath:db/seed/app/common`을 포함하면 다음 마이그레이션 실행 시 데이터셋 조회·생성·사용·수정·삭제 권한을 등록합니다. YAML 변경과 과거 이력 repair는 필요하지 않습니다. [실행 순서와 보존 정책](database-migration.md#데이터셋-권한-공통-seed--2026-11-10)을 따릅니다.

이번 등록으로 기존 역할에 권한이 자동 부여되거나 서비스 접근 정책이 변경되지는 않습니다. 단, 새 local DB의 최초 local seed는 기존 정책대로 현재 카탈로그 전체를 로컬 admin에 연결합니다. 이미 적용된 local seed는 공통 파일 추가만으로 재실행되지 않습니다. 실제 로컬·운영 DB 적용과 서버 재시작은 이번 작업에서 수행하지 않았습니다. Java 21의 격리된 테스트 DB에서 전체 62개 테스트를 통과했으며 적용·보존·재실행 검증 상세는 위 마이그레이션 문서에 기록했습니다.

## 사용자 식별 필드 전환 배포 — 2026-11-10

배포 전 app DB를 백업하고 기존 계정·역할·감사 기록을 확인합니다. 마이그레이션 위치는 app DDL과 app/common seed를 모두 포함해야 합니다. [V7→V8→V9 순서](database-migration.md#사용자-식별-체계-v7v8v9--2026-11-10)로 전체 이관한 뒤 새 백엔드와 프런트를 함께 배포합니다. V8은 common/identity의 버전 DML이므로 common을 누락하지 않습니다. V1~V6의 체크섬은 유지하며 이번 변경 때문에 repair를 실행하지 않습니다.

로그인 요청은 userId·password로 변경됐고 응답은 토큰과 userKey·userId·username을 포함합니다. 기존 프런트의 username 요청은 동작하지 않습니다. 이전 username 전용 탭 세션은 새 프런트가 제거해 재로그인하며, 기존 JWT subject가 보존된 내부 키와 일치하면 서버에서는 같은 계정을 계속 가리킵니다. 로그인 아이디·실명이 바뀌어도 기존 내부 키를 재발급하지 않습니다.

실명은 기존 데이터에서 추정하지 않아 NULL일 수 있습니다. local 신규 admin은 UUID 키·로그인 아이디 admin·예시 이름 로컬 관리자이며 기존 admin의 키는 seed 재적용 시 보존합니다. 시스템 예약값 '0'은 내부 user_key에 적용되며 로그인 가능한 시스템 계정은 없습니다. DB 접속 설정의 datasource.username은 변경 대상이 아닙니다.

실제 로컬·운영 DB 마이그레이션·서버 재시작은 이번 코드 작업에서 수행하지 않았습니다. 아래 기존 날짜의 username 기반 절차·설명은 당시 이력입니다. 상세 식별 규칙은 [ADR-031](../decisions/ADR-031-user-identity-fields.md)을 따릅니다.

## 데이터셋 생성 API 배포 — 2026-11-10

새 백엔드 배포 시 기존 app 마이그레이션 위치에서 V6__create_dataset.sql을 적용해야 합니다. 이전 버전은 변경하지 않았으므로 이번 V6 추가로 repair가 필요하지 않습니다. local/test는 기존 활성 설정, dev/prod는 기존 외부 YAML의 명시적 활성화 절차를 따릅니다. 생성 API를 호출하는 새 프런트와 대응 백엔드를 함께 배포합니다. 테이블과 시각 타입은 H2에서 검증했으며 실제 로컬·운영 DB 적용은 수행하지 않았습니다. 별도 조회·상세 경로는 제공하지 않습니다.

## 생성 화면 경로 — 2026-11-10

데이터셋 생성 입력 화면은 `/datasets/new`에서 제공합니다. 프런트는 일반 링크와 기존 탭 세션으로 페이지를 다시 열며 새 라우터를 도입하지 않았습니다. Vite preview에서 직접 접근·새로고침을 검증했습니다. 정적 호스팅으로 배포할 때는 프런트 화면 경로를 `index.html`로 연결하는 fallback이 필요하며 `/api` 요청의 기존 전달 경계는 유지해야 합니다. 운영 호스팅 설정 변경·검증은 아직 수행하지 않았습니다. 실제 데이터셋 저장은 이번 구현 범위가 아닙니다.

## 공통 생성·수정 컬럼 배포 — 2026-11-10

배포 전 DB 백업과 `auth_user`의 예약값 계정(`username='0'`) 존재 여부를 확인합니다. 존재하면 사용자와 역할 연결을 별도 정리한 뒤 적용합니다. 시스템 ID `'0'`용 로그인 계정은 생성하지 않습니다.

app은 기존 YAML의 마이그레이션 활성화 절차로 V5를 적용한 뒤 새 백엔드를 사용합니다. V1~V4 파일은 유지하므로 이번 변경에 따른 repair는 필요하지 않습니다. 기본 비활성화 상태인 dev/prod는 기존 외부 YAML 방식으로 명시적으로 활성화해야 합니다. V5는 기존 행에 적용 시각과 시스템 ID를 채우며 실제 과거 이력을 복원하지 않습니다. local에서는 이후 반복 seed가 실행되어 생성 정보는 보존하고 수정 정보만 갱신합니다.

catalog/archive는 자동 마이그레이션 대상이 아닙니다. 기존 `foundation_probe`를 사용한다면 각 DB용 `db/migration/catalog/V1__add_common_audit_columns.sql`, `db/migration/archive/V1__add_common_audit_columns.sql`을 사전 프로비저닝에서 한 번 적용한 뒤 새 DAO를 사용합니다. 신규 DB는 [정의서의 생성 DDL](../db-schema/tables/foundation/foundation-probe.md)을 적용합니다. 기존 테이블에 CREATE를 반복하거나 두 DB의 SQL을 app에 적용하지 않습니다.

시간 타입은 현재 H2에서 검증하며 다른 운영 DB를 도입하면 해당 DB의 DDL 호환성을 확인해야 합니다. 실제 로컬·운영 DB 적용은 수행하지 않았습니다. 상세 규칙과 순서는 [공통 스키마 규칙](../db-schema/schema-rules.md)과 [마이그레이션 설정](database-migration.md)을 따릅니다. 아래 이전 날짜의 UI 관련 배포 설명은 과거 이력입니다.

## 기존 UI 모듈 철거 적용 — 2026-11-09

[ADR-027](../decisions/ADR-027-remove-ui-module.md)에 따라 V3 적용 이력은 보존하고 V4에서 ui_screen_permission → ui_menu → ui_screen 순서로 삭제합니다. 이 변경은 화면·메뉴 데이터를 영구 삭제하므로 DB 백업 후 적용합니다. 기존 UI 서비스나 프런트 연동과 함께 운영하지 않습니다.

공통 반복 seed는 이력 호환을 위해 기존 파일명을 유지합니다. R__01_ui_permissions.sql은 ui:screen:manage·ui:menu:manage의 역할 연결과 권한 행을 삭제하고, R__02_ui_navigation.sql은 SELECT 1만 실행합니다. local seed는 관리자 계정·역할·현재 권한 연결만 준비합니다. V4 DDL 후 공통 01 → 공통 02 → local seed 순서이며 다른 권한과 역할은 삭제하지 않습니다. 이후 재기동에서도 UI 데이터가 재생성되지 않습니다.

이번 작업은 실제 로컬·운영 DB에 적용하지 않았습니다. 마이그레이션 활성 프로파일은 다음 기동 시 적용되며 비활성 환경은 기존 절차대로 명시적으로 활성화해야 합니다. 예전 V3 체크섬 불일치가 있는 DB는 기존 정합성 절차를 먼저 따릅니다. 자동 repair나 이력 삭제는 수행하지 않습니다. 아래 과거 UI 등록 설명과 검증 기록은 철거 전 이력입니다.

갱신일: 2026-11-09

## 목적과 적용 범위

백엔드 fat JAR 실행 시 호스트 서버의 외부 YAML을 로딩하는 방법과 비밀정보 관리 방침을 설명합니다. 현재 구현과 실행 조건을 기준으로 작성하며 미구현 변경은 적용된 것으로 설명하지 않습니다. 서버 설정·비밀정보 주입·실행 옵션·배포 절차가 변경되면 같은 변경에서 이 문서를 갱신합니다.

## 메뉴·화면 API 배포 시 DB 준비

SQL 작성 규칙은 DDL·DCL → `db/migration`, DML → `db/seed`입니다. app 위치 목록을 외부 YAML로 덮어쓰는 경우 `classpath:db/migration/app`과 `classpath:db/seed/app/common`을 모두 포함합니다. local은 추가로 `classpath:db/seed/app/local`을 사용합니다. dev/prod의 기본 비활성화 정책은 유지합니다.

이번 이관으로 기존 V3의 체크섬이 변경됩니다. 기존 적용 DB는 백업과 SQL 변경 검토 후 동일한 Flyway 데이터소스·위치로 `repair()` → `migrate()` 절차를 수행해야 합니다. 애플리케이션이 자동으로 이력을 보정하지 않습니다. 실제 DB repair는 실행하지 않았습니다. [체크섬 정리](database-migration.md#기존-v3-적용-db의-체크섬-정리)를 참고하세요.

local 프로파일은 `db/seed/app/local`의 반복 SQL로 `admin` 계정·`admin` 역할, 전체 기존 권한 연결을 준비합니다. 시작·화면 관리·메뉴 관리 메타데이터는 common의 R__02_ui_navigation.sql에서 준비합니다. 비밀번호 `admin`은 로컬 개발 전용이며 seed에는 BCrypt 해시만 저장합니다. test·dev·prod의 기본 마이그레이션 위치에는 이 seed가 없습니다. 외부 설정으로 로컬 seed 경로를 운영에 추가하지 않습니다. 재적용 시 비밀번호와 seed 소유 화면·메뉴 설정을 초기값으로 맞추므로 상세 동작은 [로컬 seed 정의](database-migration.md#로컬-app-초기-데이터-seedapplocal)를 따릅니다. 실제 관리 React 화면은 아직 구현하지 않았습니다.

app의 `V3__create_ui_navigation.sql`을 기존 [DB별 마이그레이션 절차](database-migration.md)에 따라 적용해야 합니다. local/test는 기존 YAML에서 활성화되어 있고 dev/prod는 외부 YAML의 app.migration 설정을 명시적으로 관리합니다. 감사 DB에는 새 SQL을 추가하지 않습니다.

V3는 메뉴·화면 테이블 3개를 생성하고, 공통 db/seed/app/common/R__01_ui_permissions.sql이 두 관리 권한을 등록합니다. 공통 R__02_ui_navigation.sql은 시작·관리 화면과 메뉴를 등록합니다. 관리자 계정·역할 연결은 local seed에서만 생성합니다. 승인된 역할에 `ui:screen:manage`, `ui:menu:manage`를 연결한 뒤 관리 API로 데이터를 준비합니다. 일반 요청에서 테이블·권한을 자동 등록하거나 기동 전수 검사를 수행하지 않습니다. 스키마가 없으면 API의 DB 접근은 서버 오류로 실패하며 자동 baseline을 하지 않습니다. H2·MockMvc 전체 58개 테스트를 통과했으며 운영 DB 검증을 수행한 것은 아닙니다.

## 호스트 서버의 비밀정보 관리

- DB 사용자명·비밀번호와 JWT 서명 키 등 환경별 비밀정보는 호스트 서버의 외부 YAML에 저장합니다. 프로젝트 설정에 환경 변수를 사용하지 않습니다.
- 파일은 UTF-8로 저장하고 JDBC·인증 등 주제별로 나눕니다. 실제 비밀값을 저장소, JAR, 컨테이너 이미지 또는 배포 아카이브에 포함하지 않습니다.
- 예시 경로는 Windows의 `C:/secure/`, Linux의 `/etc/image-ai/`입니다. 서버에서 관리할 절대 경로를 정하고 앱 실행 계정에 읽기 권한, 운영 관리 주체에 필요한 수정 권한만 부여합니다. 상위 디렉터리 접근 권한도 함께 제한합니다.
- 실행 명령에는 파일 경로만 지정하고 비밀값을 직접 넣지 않습니다. 파일 내용을 로그·실행 결과·문서에 복사하지 않으며, 백업 파일도 같은 접근 정책으로 관리합니다.
- 비밀값 변경 후에는 앱을 재시작합니다. 현재 실행 중 자동 재로딩 기능은 없습니다.

예시 파일 구성:

```text
C:/secure/
  jdbc.yaml
  auth.yaml
```

`jdbc.yaml`의 구조 예시입니다. 아래 값은 실제 접속 정보로 바꿔야 하는 자리표시자입니다. 드라이버에 필요한 의존성이 배포 JAR에 포함되어 있어야 합니다.

```yaml
datasource:
  app:
    url: "<업무 DB JDBC URL>"
    username: "<업무 DB 사용자명>"
    password: "<업무 DB 비밀번호>"
    driver-class-name: "<JDBC 드라이버 클래스>"
  catalog:
    url: "<catalog DB JDBC URL>"
    username: "<catalog DB 사용자명>"
    password: "<catalog DB 비밀번호>"
    driver-class-name: "<JDBC 드라이버 클래스>"
  archive:
    url: "<archive DB JDBC URL>"
    username: "<archive DB 사용자명>"
    password: "<archive DB 비밀번호>"
    driver-class-name: "<JDBC 드라이버 클래스>"
```

현재 일반 실행은 업무 `app` DB 외에 legacy `catalog`·`archive` 데이터소스도 구성하므로 dev/prod 외부 파일에 필요한 연결 설정을 제공합니다.

`auth.yaml`의 구조 예시입니다. 운영용 키는 UTF-8 기준 32바이트 이상의 별도 비밀 키로 준비하고 아래 자리표시자를 교체합니다.

```yaml
app:
  auth:
    jwt:
      secret: "<운영 전용 JWT 서명 키>"
```

## additional-location으로 외부 파일 추가

`spring.config.additional-location`은 기본 설정 위치를 유지하면서 외부 파일을 추가합니다. 외부 파일에 동일한 키가 있으면 내부 YAML 값을 덮어쓰고, 외부에 없는 항목은 내부 설정을 유지합니다. 환경 변수·JVM 시스템 프로퍼티·명령행에서 같은 설정 키를 별도 지정하면 해당 소스가 YAML보다 우선할 수 있으므로 비밀값은 외부 YAML에 모아 관리합니다.

단일 파일 예시입니다. `local`은 설명용이며 운영 배포는 아래 dev/prod 절차를 따릅니다.

```powershell
java -jar backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=local --spring.config.additional-location=file:C:/secure/jdbc.yaml
```

이 경우 내부 `application-local.yaml`이 import하는 `jdbc-local.yaml`의 값 위에 외부 JDBC 설정을 적용합니다. 다른 프로파일의 로컬 기본값을 운영값으로 간주하지 않습니다.

### 파일이 여러 개인 경우

쉼표로 파일 경로를 나열합니다. 동일 키가 여러 추가 파일에 있으면 뒤에 지정한 파일이 우선합니다. 주제별 파일에서는 가능한 한 키가 겹치지 않게 관리합니다.

```powershell
java -jar backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=local "--spring.config.additional-location=file:C:/secure/jdbc.yaml,file:C:/secure/auth.yaml"
```

공백이 포함된 경로는 위 예시처럼 옵션 전체를 따옴표로 감쌉니다. 각 파일 경로에 `file:`을 붙이고 파일명을 명시합니다. 파일 목록에서 쉼표 뒤에 불필요한 공백을 넣지 않습니다.

디렉터리를 지정할 수도 있지만, 이때는 마지막 `/`가 필요하고 기본적으로 `application.yaml`과 `application-{profile}.yaml` 같은 이름을 탐색합니다. 해당 디렉터리의 임의 이름 YAML을 전부 읽는 기능이 아니므로 `jdbc.yaml`, `auth.yaml`처럼 관리하는 경우 파일을 각각 지정합니다. 프로파일별 변형 파일이 있으면 그 파일도 로딩 대상이므로 함께 관리합니다.

필수 서버 설정에는 `optional:`을 붙이지 않습니다. 지정 파일이 없으면 시작 실패로 드러나게 합니다. `spring.config.location`은 기본 탐색 위치를 대체하므로 기존 설정을 유지하며 값을 추가하는 용도로 사용하지 않습니다.

### dev/prod 실행

서버의 JDBC·인증 YAML 경로를 지정합니다.

```powershell
java -jar backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=prod "--spring.config.additional-location=file:C:/secure/jdbc.yaml,file:C:/secure/auth.yaml"
```

Linux 예시:

```bash
java -jar backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=prod --spring.config.additional-location=file:/etc/image-ai/jdbc.yaml,file:/etc/image-ai/auth.yaml
```


## 정적 런타임 설정과의 경계

### 데이터소스별 DB 설정

프로파일 활성화, 다중 SQL 위치, seed, 빈 목록 처리는 [DB 마이그레이션 설정](database-migration.md)을 따릅니다.

local/test의 `audit` 데이터소스는 업무 DB와 별도의 H2 파일을 사용합니다. backend 기준 local 경로는 `./data/image-ai-audit`, test 경로는 `./target/image-ai-platform-audit-test`입니다. dev/prod에서 사용할 경우 외부 JDBC YAML에 `datasource.audit.url`, 사용자명, 비밀번호와 드라이버를 지정합니다.

Flyway 실행은 `app.migration.enabled`로 제어하며 기본값은 false, local/test에서는 true입니다. `app-locations`와 `audit-locations`은 같은 설정 그룹에서 각 DB의 SQL 경로를 지정합니다. 각 DB가 자기 이력 테이블을 관리합니다. 현재 audit의 실제 업무 SQL은 없습니다.

로컬에서는 Vite 개발 서버와 미리보기 서버가 시작 시 `bin/local.settings.ps1`의 `BackendPort`를 읽습니다. 포트를 바꾸면 백엔드와 Vite를 재시작합니다. 브라우저는 항상 같은 출처의 `/api`를 호출하므로 정적 파일 배포 시에는 Nginx의 `/api/` 프록시 대상에 배포 환경의 백엔드 주소를 지정합니다.

`RuntimeConfig`는 클래스패스 `config/runtime/*.properties`를 자체 로딩합니다. Spring의 `additional-location`은 이 정적 로더의 탐색 경로나 값을 변경하지 않습니다. DB 자격 증명은 Spring 데이터소스 생성에 사용하므로 외부 YAML에서 관리합니다. 런타임 로더의 폴더·파일 INFO/WARN 로그는 Spring이 읽은 외부 YAML의 로딩 목록을 의미하지 않습니다.

## 관련 문서와 유지 관리

### Windows 로컬 백엔드 JDK 선택

`bin/start-local-backend.ps1`은 `$PSScriptRoot`의 상위 저장소에서 `backend` 절대 경로를 구합니다. `Push-Location`으로 Maven 실행 위치를 고정하고 `-Dspring-boot.run.workingDirectory=<backend 절대 경로>`로 Spring Boot 자식 프로세스의 작업 디렉터리도 명시합니다. 호출 위치와 무관하게 local YAML의 `jdbc:h2:file:./data/...`는 `backend/data/`를 사용합니다. 종료 시 호출자의 작업 디렉터리는 복원합니다. IDE나 JAR 직접 실행에는 이 스크립트의 고정 정책이 적용되지 않습니다.

2026-11-09 검증: Spring Boot Maven Plugin 4.1.2의 실제 플러그인 명세에서 `spring-boot.run.workingDirectory` 속성을 확인했습니다. Windows PowerShell 5.1에서 저장소 루트·frontend·임시 폴더를 호출 위치로 자동 검증했습니다. JVM 호출만 대역으로 교체해 실제 스크립트의 Maven 실행 위치, `spring-boot:run` 목표, backend 작업 디렉터리 인자와 호출 위치 복원을 모두 확인했습니다. 이번 검증에서는 서버를 기동하거나 DB 파일을 이동·수정하지 않았습니다.

`bin/start-local-backend.ps1`은 `bin/local.settings.ps1`의 `BackendJavaHome`에 지정한 `bin/java.exe`로 Maven과 Spring Boot를 실행합니다. 기본값은 `C:\Program Files\Java\jdk-21`입니다. 클래스 파일 버전 65(Java 21)를 Java 17(최대 61)로 실행하는 오류를 해결하기 위해 런타임 선택을 명시했습니다. 이 경로는 Windows 로컬 실행 전용이며 서버 외부 YAML 설정과 별개입니다.

Maven은 PATH에서 찾은 `mvn`의 설치 디렉터리를 기준으로 표준 배포판의 `boot/plexus-classworlds-*.jar`와 `bin/m2.conf`를 사용해 직접 기동합니다. 실행 스크립트는 환경 변수를 읽거나 설정하지 않습니다. `mvn.cmd`의 환경 변수 옵션, rc 스크립트 및 `.mvn/jvm.config` 로딩은 이 실행 경로에 적용하지 않습니다. Maven 래퍼나 별도 shim 설치는 현재 지원 범위에 없습니다. Linux/macOS의 `.sh` 실행은 기존처럼 Java 21 이상을 사용하는 Maven 환경을 준비해야 합니다.

재검증 시 저장소 루트에서 다음 명령을 실행하고, 시작 로그의 Java 버전이 21 이상인지 확인합니다.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\bin\start-local-backend.ps1
```

별도 PowerShell에서 응답을 자동 확인합니다.

```powershell
. .\bin\local.settings.ps1
$response = Invoke-RestMethod -Uri "http://localhost:$BackendPort/api/health"
if ($response.status -ne 'UP') { throw '백엔드 헬스체크 실패' }
```

2026-11-08 검증: Windows PowerShell 실행에서 Java 21.0.13으로 Spring Boot 기동, Tomcat 8080 포트 시작 및 헬스체크 `UP`을 확인했습니다. Maven 캐시 쓰기와 로컬 HTTP 확인에는 실행 환경의 추가 권한이 필요했습니다. 업무 코드 변경은 없으며 Maven 테스트는 이번 수정에서 실행하지 않았습니다.

### 로컬 프런트 실행과 검증

`bin/start-local.ps1`은 `bin/start-local-frontend.ps1`을 Windows PowerShell에서 실행합니다. 프런트 스크립트는 실행할 때마다 `npm install --no-audit --no-fund`로 의존성을 동기화합니다. `SkipFrontendBuild`가 false이면 빌드 성공 후 `npm run preview`를 실행합니다. 미리보기 포트는 Vite가 `bin/local.settings.ps1`의 `FrontendPort`를 직접 읽으며 명령행으로 전달하지 않습니다. API 프록시 포트는 같은 파일의 `BackendPort`를 사용합니다.

Windows PowerShell에서 `npm run preview -- --port $Port`를 호출했을 때 실제 npm 스크립트가 `vite preview 4173`으로 실행되는 문제를 재현했습니다. 이때 Vite는 포트 숫자를 프로젝트 경로로 해석하므로 빌드가 성공했어도 해당 하위 경로의 `dist`가 없다는 오류가 발생했습니다. 포트를 설정 파일에서 읽도록 변경해 인자 전달을 제거했습니다.

재검증은 저장소 루트에서 다음 명령으로 통합 실행이 호출하는 프런트 스크립트를 직접 실행합니다.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\bin\start-local-frontend.ps1
```

빌드가 성공하고 `vite preview` 뒤에 포트 숫자가 위치 인자로 출력되지 않으며 설정한 주소로 기동하는지 확인합니다. 별도 PowerShell에서 다음 자동 확인을 실행합니다.

```powershell
$settingsPath = Join-Path (Get-Location) 'bin/local.settings.ps1'
. $settingsPath
$response = Invoke-WebRequest -Uri "http://127.0.0.1:$FrontendPort/" -UseBasicParsing
if ($response.StatusCode -ne 200 -or $response.Content -notmatch 'id="root"') {
    throw '프런트 미리보기 응답 검증 실패'
}
```

2026-11-08 검증: 수정 전 Windows PowerShell에서 빌드 성공 후 `vite preview 4173`과 `dist` 오류를 재현했습니다. 수정 후 동일 프런트 스크립트에서 빌드 성공 및 `http://127.0.0.1:4173/` 기동 출력을 확인했습니다. HTTP 응답 검증은 실행 환경의 소켓 접근 제한·연결 시간 초과로 완료하지 못했습니다. 백엔드 실행과 두 창을 여는 통합 실행 자체는 이번 검증에서 실행하지 않았습니다.

- [아키텍처](../architecture/architecture.md)
- [애플리케이션 설정 모듈](../plans/backend/stage-application-settings.md)
- [ADR-004 외부 JDBC YAML](../decisions/ADR-004-datasource-config-files.md)
- [ADR-013 Spring YAML 우선 관리](../decisions/ADR-013-topic-based-spring-yaml.md)
- [Spring Boot 외부 설정 공식 문서](https://docs.spring.io/spring-boot/reference/features/external-config.html): 추가 위치, 우선순위, 파일 import, 디렉터리와 프로파일별 파일 처리의 기준

향후 외부 설정 경로·파일 구성·비밀정보 전달·프로파일·JAR 실행 옵션·배포 절차를 변경하면 이 문서의 명령, 예시 YAML, 현재 구현 제약과 검증 여부를 같은 변경에서 갱신합니다. 코드에서 제거한 호환 옵션은 문서에서도 제거하고 실행하지 않은 절차를 검증 완료로 기록하지 않습니다.

## 로컬 V3 체크섬 정리 완료 기록

2026-11-08 로컬 app 파일 DB를 백업한 뒤 V3 체크섬 불일치만 확인해 Flyway repair·migrate를 실행했습니다. 반복 seed 3개와 전체 이력 검증이 성공했고 관리자 역할·권한 연결 및 화면 정보를 확인했습니다. 이는 위 미실행 기록 이후의 로컬 조치이며 다른 환경 DB의 repair를 의미하지 않습니다. 백업 위치와 상세 결과는 [마이그레이션 검증 기록](database-migration.md#로컬-db-체크섬-정리-실행-결과)을 참고합니다. 백엔드는 재시작하지 않았습니다.

## 로컬 루프백 주소 로그인 CORS

local YAML의 app.cors.allowed-origin은 localhost와 127.0.0.1 각각의 5173·4173 출처를 허용합니다. 브라우저 주소가 127.0.0.1이면 Origin도 해당 호스트로 전달되며, Vite가 백엔드로 프록시한 요청에도 이 출처 검사가 적용됩니다. localhost 허용만으로 127.0.0.1이 허용되지는 않습니다. dev/prod 허용 출처는 이번 변경에서 확대하지 않았습니다.

2026-11-09 수정 전 실제 미리보기 프록시에 Origin=http://127.0.0.1:4173을 포함한 admin 로그인이 HTTP 403과 Invalid CORS request로 거부되는 것을 재현했습니다. Origin 없는 동일 요청은 HTTP 200이었습니다. 설정 변경 후 실행 중인 백엔드를 재시작해야 적용됩니다.

수정 후 Java 21.0.13·Maven 3.10.0에서 전체 60개 테스트가 통과했습니다. local 프로파일로 네 출처의 preflight와 admin 로그인 성공·토큰 발급을 MockMvc에서 확인하고 미허용 출처 거부 검증을 유지했습니다. 실행 중인 서버 DB를 사용하지 않도록 mvn test에 검증 전용 datasource.app.url=jdbc:h2:mem:loopback-login-app;DB_CLOSE_DELAY=-1 및 datasource.audit.url=jdbc:h2:mem:loopback-login-audit;DB_CLOSE_DELAY=-1을 지정했습니다. 실제 서버 재시작과 재시작 후 브라우저 조작은 수행하지 않았습니다.

## 데이터 파일 저장 설정 — 2026-11-13

폴더 업로드(ADR-046)는 선택 폴더부터의 상대 경로를 DB 원본명에만 저장합니다. 디스크의 폴더는 서버 저장 설정과 DB에서 조회한 데이터셋 ID로 정해집니다. 데이터 파일의 UUID + 확장자는 마지막 파일명의 확장자를 사용하며 대소문자를 유지합니다. 확장자가 없는 파일은 UUID로 저장합니다(ADR-045).

2026-11-13 21:22(KST) 적용: 기존 8080 바인딩 프로세스를 종료하고 bin/start-local-backend.ps1을 숨김 창으로 재실행했습니다. local app DB에 V25 적용 및 /api/health HTTP 200, {"status":"UP"}를 확인했습니다. V24는 앞선 21:15 재시작에서 이미 적용했습니다. 브라우저 실제 폴더 선택 조작은 검증하지 않았습니다.

`application.yaml`의 기본 저장 설정은 다음과 같습니다. 외부 YAML에서는 `spring.config.additional-location`으로 재정의할 수 있습니다.

```yaml
app:
  storage:
    images:
      directory: ./data/dataset/
      directory-pattern: "{dataset_id}/images"
      legacy-directory: ./data/images
    files:
      directory: ./data/dataset
      directory-pattern: "{dataset_id}/files"
      legacy-directory: ./data/files
```

`directory`는 파일 저장 기준 경로이며, 상대 경로는 백엔드 실행 작업 디렉터리를 기준으로 해석합니다. `directory-pattern`은 상대 경로이며 포함된 모든 `{dataset_id}`를 DB에서 읽은 ID로 치환합니다. 폴더명 일부에도 쓸 수 있으며, 등록되지 않은 중괄호 토큰은 설정 오류로 처리합니다. 예를 들어 이미지 DB 경로는 `d1/images/<파일명>`이고 실제 위치는 `./data/dataset/d1/images/<파일명>`입니다. 루트 경로에는 토큰을 사용할 수 없습니다. 저장할 때 루트와 완성된 파일 경로를 캐노니컬 경로로 해석하고, 파일이 루트 안에 있으면 루트 기준 상대 경로를 DB에 저장합니다. 패턴 변경은 이후 업로드와 교체에 적용됩니다.

조회할 때는 DB에 저장된 상대 경로를 현재 `directory`에서 찾습니다. 파일이 없으면 같은 상대 경로를 `legacy-directory`에서 찾습니다. 기본 이전 경로는 이미지의 `./data/images`, 데이터 파일의 `./data/files`입니다. 기존 환경에서 별도 저장 경로를 사용했다면 해당 경로를 각 `legacy-directory`에 지정합니다. app Flyway V32는 이미지와 이미지 이력의 원본·썸네일 상대 경로 컬럼을 300자로 확장합니다.

현재 servlet multipart 파일 한도는 app.storage.images.max-file-size를 참조하고 요청 한도는 11MB입니다. 이미지·데이터 파일 모두 기본 10MB이며, 데이터 파일 최대값만 올려도 multipart 공통 한도가 먼저 적용됩니다. 운영에서 한도를 변경할 때 공통 multipart 파일/요청 한도와 두 유형별 한도를 함께 확인합니다. 유형별 실제 검증은 각 서비스가 수행합니다.

데이터 파일은 다운로드 전용 application/octet-stream이며 내용을 실행·파싱하거나 썸네일을 만들지 않습니다. 교체·삭제된 파일도 디스크에 보존합니다. 백업·복구 시 app DB와 이미지 루트 및 데이터 파일 루트를 함께 관리합니다. 물리 삭제 배치는 이번 구현 범위에 없습니다.

로컬 검증: 2026-11-13 20:54(KST), 8080 바인딩 프로세스를 종료한 뒤 bin/start-local-backend.ps1을 숨김 창으로 재실행했습니다. V23와 파일 권한 seed 적용 및 8080 기동 후 http://127.0.0.1:8080/api/health에서 HTTP 200과 {"status":"UP"}를 확인했습니다. 프런트 빌드와 선별 테스트는 통과했으며 브라우저 실제 조작은 검증하지 않았습니다.

2026-11-13 21:03(KST) 후속: ADR-044의 이미지 포함 바이너리 업로드를 반영해 같은 스크립트로 백엔드를 재시작했습니다. /api/health HTTP 200, {"status":"UP"} 확인. DB·설정 변경은 없으며 데이터 파일은 이미지여도 썸네일을 생성하지 않습니다.

## 아티팩트와 파일

새 backend는 app DB V26__create_artifacts_and_sets.sql과 app/common의 R__06_artifact_permissions.sql을 사용합니다. 과거 마이그레이션은 변경하지 않았습니다. dev/prod는 기존 외부 YAML의 app.migration.enabled 및 app DDL·app/common 위치 설정으로 명시적으로 적용합니다. workspace 테이블이 선행되어야 합니다. 다른 DB에 새 테이블을 만들지 않습니다.

local 전용 R__local_artifact_permissions는 기존 admin 역할에 pipeline:artifact의 create/read/update 권한을 연결합니다. 운영 역할에는 자동 부여하지 않습니다. 내부 서비스 호출에는 아티팩트 권한과 활성 워크스페이스 멤버십이 필요합니다. 관리자 역할 이름으로 우회하지 않습니다.

일반 파일 설정은 application.yaml에 직접 추가했습니다.

```yaml
app:
  storage:
    artifacts:
      default-root: local
      roots:
        local: ./data/artifacts
      max-file-size: 10MB
```

DB 파일 위치는 root_key와 relative_path이며 절대 경로를 저장하지 않습니다. 루트 키는 각 서버가 동일한 파일을 가리키도록 해석해야 합니다. root_key의 경로를 바꿀 때는 기존 파일을 먼저 이관해야 합니다. 기본 경로는 backend 작업 디렉터리 기준입니다. 별도 라이브러리·환경 변수·설정 import는 추가하지 않았습니다. NAS·S3 연결 및 마운트 상태 검사는 이번 범위가 아니며 기본 로컬 저장을 NAS 운영 구성으로 간주하지 않습니다.

향후 [출력 보호 정책](../decisions/ADR-101-output-artifact-storage.md) 적용 시 미보호 출력의 작업 루트도 영속 저장 경로로 관리합니다. 유효한 참조가 있는 outputs 파일은 작업 폴더 정리에서 제외하고, 경로 변경이나 재배포 후에도 기존 루트 키로 읽을 수 있어야 합니다. 현재 구현은 모든 출력을 아티팩트 루트에 복사합니다.

내부 파일 등록 크기는 app.storage.artifacts.max-file-size에서 제한합니다. 등록 시 스트림에서 크기와 SHA-256을 계산하고, 확정 시 파일을 다시 읽어 검증합니다. 아티팩트 REST 경로는 제공하지 않습니다. [ADR-051](../decisions/ADR-051-in-process-artifact-lifecycle.md)

DB와 아티팩트 파일 루트를 같은 복구 시점으로 백업합니다. 삭제·보호 해제·보관 만료에 따른 자동 정리는 제공하지 않습니다. 프로세스 중단이나 보상 실패로 미공개 파일이 남을 수 있으며 자동 고아 정리는 후속입니다. 기존 데이터셋 파일의 자동 등록·복사·삭제 보호를 구현한 것은 아닙니다.

app DB V60은 V26으로 생성된 아티팩트셋 테이블 세 개가 비어 있으면 삭제합니다. 기존 셋이 있으면 `legacy_artifact_set`, `legacy_artifact_set_version`, `legacy_artifact_set_member`로 이름을 바꾸고 참조 관계와 데이터를 보존합니다. 기존 권한 데이터는 유지합니다. [ADR-130](../decisions/ADR-130-retire-artifact-sets.md) 셋 API는 폐기했고, 권한 시드는 아티팩트 권한만 등록합니다. [ADR-049](../decisions/ADR-049-artifact-file-unification.md)

## 데이터셋 버전 관리 — 2026-11-23

app DB에 V27__create_dataset_versions.sql을 적용합니다. 기존 마이그레이션은 변경하지 않으며 기존 데이터셋에서 자동 버전을 만들거나 파일을 복사하지 않습니다. 공통 R__07_dataset_version_permissions는 version:read/create를 등록하고, local 전용 R__local_dataset_version_permissions는 admin 역할에 연결합니다. 운영 역할에는 자동 부여하지 않습니다.

새 파일 설정·외부 환경 변수·저장소는 추가하지 않았습니다. 과거 파일 바이트는 기존 app.storage.images.directory 및 app.storage.files.directory에서 읽습니다. DB와 두 파일 저장 영역을 함께 보전합니다. 과거 파일 행·바이트를 임의로 삭제하거나 이동하면 재현이 깨질 수 있습니다. 새 FK는 버전이 있는 데이터셋과 참조 파일 행의 물리 삭제를 차단합니다. 기존 데이터셋 삭제 API의 409를 처리하는 프런트도 함께 배포해야 합니다.

버전 관리 화면은 /datasets/versions?datasetId=...로 직접 접근할 수 있습니다. 생성·목록·상세·고정 원본 다운로드를 제공하며 자동 생성·버전 폐기는 포함하지 않습니다. 과거 버전으로 편집 시작은 아래 후속 배포 범위를 따릅니다. 운영 배포는 기존 외부 YAML의 app 마이그레이션 활성화·백업 절차를 따릅니다.

검증·로컬 적용: 백엔드 선별 테스트 26개(DatasetVersionTest 5개 및 기존 삭제/이미지/파일 테스트)와 프런트 Node 테스트 34개, 프런트 빌드·백엔드 package가 통과했습니다. Chromium에서는 응답 대체 방식으로 생성/상세/과거 원본 다운로드/권한 오류/재시도와 40개 버전·200개 항목의 표 스크롤·컬럼 조절·모바일/짧은 창을 검증했습니다. 실제 서버와 연결한 브라우저 전체 시나리오를 검증한 것은 아닙니다.

기존 8080 프로세스가 없는 상태에서 local H2 파일을 /tmp/dataset-version-before-v27에 백업하고 Linux의 기존 bin/start-local-backend.sh로 기동했습니다. PowerShell이 없어 Windows ps1 대신 sh를 사용했습니다. V27과 관련 반복 seed가 적용되어 현재 app 스키마는 V27입니다. GET /api/health의 UP 및 admin 인증 후 GET /api/datasets/version-targets의 200을 확인했습니다. 로컬 선택 대상이 비어 있어 실제 파일을 포함한 버전 생성·목록 확인은 하지 않았으며, 검증용 로컬 버전은 생성하지 않았습니다. 기동 로그는 /tmp/version-local-backend.log입니다. 운영 DB에는 적용하지 않았습니다.

## 과거 데이터셋 버전으로 편집 시작 — 2026-11-23

신규 DDL 없이 V27 스키마를 그대로 사용합니다. R__08_dataset_version_restore_permission.sql이 dataset:version:restore를 등록하고 local 전용 R__local_dataset_version_restore_permission.sql이 admin 역할에 연결합니다. 운영 역할에는 자동 부여하지 않습니다. 기존 version:read/create 또는 파일 수정 권한만으로는 편집본을 교체할 수 없습니다. read와 restore 및 기존 관리 범위를 함께 요구합니다.

파일을 복사·이동·삭제하지 않고 기준 버전의 기존 파일 ID·저장 경로·썸네일을 재사용합니다. 현재 파일 목록은 바뀌지만 확정된 버전 목록과 바이트는 보전합니다. 해당 파일 원본의 존재·읽기 가능·크기를 적용 전에 검사합니다. 기존 파일 관리 화면·원본 다운로드와 기존 개별 버전 작업 이력을 사용합니다.

공유 편집본의 변경이므로 보존할 미확정 상태가 있으면 사용자가 먼저 버전을 생성해야 합니다. 자동 백업 버전이나 base_version_id는 추가하지 않았습니다. 적용 완료가 불명확할 때 무조건 재요청하지 말고 현재 이미지·데이터 파일 목록을 확인합니다. 자세한 계약은 [API](../api/api.md#과거-버전으로-편집-시작--2026-11-23)를 따릅니다.

검증: 백엔드 선별 30개·프런트 테스트 36개와 양쪽 빌드/package가 통과했습니다. 브라우저는 응답 대체로 v5 기준 편집본 적용·파일 편집·v10 생성과 취소/실패 상태를 확인했습니다. 실제 로컬 편집본을 검증용으로 교체하거나 새 버전을 만들지는 않았습니다.

로컬 적용: 기존 8080 백엔드 종료 여부를 확인하고 local H2 파일을 /tmp/dataset-version-before-restore에 백업한 뒤 기존 Linux bin/start-local-backend.sh로 기동했습니다. PowerShell이 없는 환경이므로 ps1 대신 sh를 사용했습니다. app 스키마는 V27을 유지하고 신규 공통/local 권한 반복 seed 2개만 적용했습니다. GET /api/health UP 및 admin 인증 후 version-targets 200을 확인했습니다. 실제 로컬 편집본은 바꾸지 않았습니다. 기동 로그는 /tmp/version-restore-local.log입니다. 운영 DB에는 적용하지 않았습니다.

## 버전 관리 독립 페이지 — 2026-11-23

프런트 메뉴·경로를 /datasets/versions로 분리했습니다. 프록시/정적 서버는 이 직접 접근에도 기존 SPA index.html fallback을 적용해야 합니다. 이전 manage/images의 tab=versions 링크는 브라우저에서 datasetId를 유지해 새 주소로 전환합니다. 이미지·파일 편집 페이지와 메뉴 이동은 datasetId 쿼리를 전달합니다. 백엔드 API·DB·권한 변경이 없으며 이번 프런트 작업으로 백엔드를 재시작하지 않습니다.

프런트 빌드·Node 테스트 38개와 Chromium 응답 대체 기반 페이지 왕복 검증이 통과했습니다. 백엔드·DB는 변경하지 않았습니다.

## 통합 데이터셋 관리 페이지 — 2026-11-23

현재 진입점은 /datasets/manage?datasetId=... 하나입니다. 독립 버전 메뉴는 제거했고 /datasets/versions와 /datasets/images의 기존 주소는 통합 주소로 연결합니다. 편집 중 mode=edit는 새로고침 후 현재 편집본 재진입용이며 과거 버전을 자동 적용하지 않습니다. 스냅샷 API·권한·DB 스키마는 변경하지 않았습니다. 프런트 빌드와 테스트 39개·응답 대체 브라우저 시나리오가 통과했습니다. 이번 프런트 변경으로 백엔드를 재시작하지 않았습니다. 위 독립 버전 페이지 배포 기록은 이전 UI 이력입니다.

## 스테이지 편집·저장 적용 — 2026-11-30

V33은 app DB에 processor 4개와 stage 7개 테이블을 생성합니다. 운영에는 기존 절차대로 백업 후 migration을 적용하고 필요한 역할에 `stage:definition:read/create/update/publish`를 명시적으로 연결합니다. common R__09는 권한 정의만 만들며 운영 관리자에게 자동 부여하지 않습니다. 이번 작업에서 운영 DB에는 적용하지 않았습니다.

local 전용 R__local_z_stage_seed는 workspace seed 이후 두 공통 공간에 편집 예시 프로세서 3개씩과 admin의 정의 관리 권한을 추가합니다. 운영 프로필은 local seed 경로를 포함하지 않습니다. 예시 code_ref는 편집용이며 실제 파이썬 실행·파일 출력은 지원하지 않습니다. 운영 카탈로그 등록·스크립트 배포 API는 후속이므로 빈 카탈로그인 공간에서는 프로세서 배치가 불가능합니다.

프런트는 npm install 후 기존 빌드 명령을 사용합니다. @xyflow/react 12를 추가했고 캔버스 페이지는 별도 청크로 불러옵니다. 새 설정값·환경 변수는 추가하지 않았습니다.

Linux 검증 환경은 Maven·JDK가 부족하여 /tmp에 JDK21/Maven을 준비했고, 환경 프록시와 시스템 CA를 사용하는 임시 Maven 설정으로 검증했습니다. 프로젝트 설정에는 추가하지 않았습니다. 기존 bin/start-local-backend.sh를 통해 local 8080 서버를 기동했고 GET /api/health의 UP을 확인했습니다. 프런트 Vite는 local.settings.ps1의 4173에서 실행했습니다. 기존 앱 리스너가 없어서 종료한 프로세스는 없습니다.

local DB에는 V33과 local 예시 seed가 적용됐으며 Chromium으로 확인용 스테이지를 생성했습니다. 데이터셋 파일과 기존 버전은 변경하지 않았습니다. 선별 검증 결과는 [구현 결과](../plans/backend/pipeline-flow-persistence-design.md#구현-결과--2026-11-30)를 따릅니다.

## 파이프라인 정의 저장 적용 — 2026-11-30

V34는 app DB에 파이프라인 정의 7개 테이블을 추가합니다. 기존 V33과 스테이지 파일은 수정하지 않았습니다. 운영 적용 시 백업·migration 후 R__10의 pipeline:definition:read/create/update/publish를 필요한 역할에 명시적으로 연결합니다. local의 R__local_pipeline_permissions만 admin에 자동 부여하며 운영 프로필은 해당 seed를 읽지 않습니다. 배치할 스테이지는 같은 공간에서 먼저 공개해야 합니다.

기존 local 앱의 프로세스·프로필·포트를 확인하고 종료한 뒤 bin/start-local-backend.sh로 8080 local 백엔드를 재기동했습니다. V34 적용 및 /api/health UP을 확인했습니다. 검증 환경은 기존 /tmp의 JDK21·Maven·프록시 설정을 재사용했으며 프로젝트 설정값·환경 변수·의존성은 추가하지 않았습니다. Vite 4173의 실제 API로 확인용 파이프라인과 공개 스테이지를 생성했습니다. 운영 DB·기존 데이터셋 파일은 변경하지 않았습니다. 실행 엔진 배포는 이번 범위가 아닙니다.

## 스테이지 실행 엔진 적용 — 2026-12-01

V35는 app DB에 stage_run·stage_run_input·processor_run·processor_attempt·processor_attempt_input·processor_attempt_output·stage_run_output을 추가합니다. R__11은 stage:execution:run/read 권한 카탈로그만 등록하고 local 전용 R__local_z_stage_execution이 admin에 연결합니다. 운영에는 기존 절차대로 백업·migration 후 필요한 역할에 명시적으로 부여합니다. 스테이지 실행자는 stage:definition:read 및 pipeline:artifact:read/create/update도 필요하고 데이터셋 입력이면 dataset:version:read가 필요합니다.

일반 설정은 application.yaml의 app.stage-execution이며 프로필 차이만 application-local.yaml에서 덮어씁니다. 비밀값이나 외부 운영 매핑은 기존 spring.config.additional-location YAML 방식으로 제공합니다. 환경 변수를 읽는 프로젝트 코드는 추가하지 않았습니다.

```yaml
app:
  stage-execution:
    work-directory: /srv/image-ai/stage-runs
    timeout: PT5M
    max-log-bytes: 65536
    plugin-root: /srv/image-ai/plugins
    runtimes:
      - runtime-ref: image-python-v1
        executable: /srv/image-ai/python/image-v1/bin/python
```

processor_version.code_ref는 plugin-root 아래의 상대 디렉터리(예: image-resize-v1)로 저장하고 runtime_ref는 실행 모드에 맞춰 지정하며 entry_point는 배포 폴더 안의 상대 파일이어야 합니다. 현재는 공통 실행 계약 2만 지원합니다. 공개된 배포 경로의 코드를 덮어쓰지 말고 새 배포 식별자·프로세서 버전으로 등록합니다. 서버에 없는 폴더와 진입점은 실행 요청에서 거부합니다. 사용자 임의 코드 업로드·OS 샌드박스는 지원하지 않습니다.

local 프로필의 기본 실행 모드는 `docker`입니다. `native`로 전환하면 `local-python`은 Windows 사용자 홈 기준 `${user.home}\anaconda3\envs\img-ai-py311\python.exe`를 실행합니다. `executable`에는 환경 폴더와 실행 파일 이름을 모두 지정합니다. 설치 위치가 다르거나 Linux에서 local 프로필로 네이티브 실행을 한다면 외부 YAML에서 `app.stage-execution.runtimes`의 매핑을 재지정합니다. Docker 컨테이너 내부 Python은 이 설정의 영향을 받지 않습니다.

local 시드는 두 공통 공간에 「이미지 회전」 프로세서를 추가합니다. 해당 Python에 Pillow가 필요합니다. 기존 목업 전처리·학습·평가는 이 매핑을 사용하지 않으며 실제 학습을 실행하는 것으로 오인하지 않습니다.

`app.stage-execution.timeout` 하나로 실행 시간을 제한합니다. 기본값은 `PT5M`이며 양수로 지정합니다. 이전 `scheduler-timeout` 설정은 제거합니다. 현재 Java 실행기가 적용하고 [동일 기한의 스케줄러 복구](../decisions/ADR-091-java-execution-timeout.md)는 설계 단계입니다.

[GPU 상태별 만료 시각](../plans/backend/gpu-lease-design.md#상태별-만료-시각)에 사용할 설정은 `application.yaml`의 `app.stage-execution.gpu-wait-timeout`(`PT1H`), `reservation-timeout`(`PT1M`), `preparation-timeout`(`PT30M`), `timeout`(`PT5M`)입니다. 예약·준비·실행 승인 서비스는 각 단계 진입 시 DB에 기한을 저장합니다. 이후 설정 변경은 저장된 기한을 연장하지 않습니다. 주기 감시는 후속 작업입니다.

백엔드 기동 전에 app DB에 V48~V51이 필요합니다. local은 Flyway가 자동 적용합니다. 자동 마이그레이션이 꺼진 환경에서는 배포 전에 적용합니다. V49·V50은 H2의 메타데이터와 `EXECUTE IMMEDIATE`로 기존 무명 상태 제약을 교체합니다. V51은 잠금 대기 후 실제 시각 조회를 위해 H2의 `CREATE ALIAS` 권한이 필요합니다. H2 이외 DB에서는 별도 호환성 검토가 필요합니다.

`app.stage-execution.work-root-key`는 `work-directory`의 저장소 식별자이며 로컬 기본값은 `work`입니다. 서로 다른 디스크는 별도 키를 지정합니다. 동일 저장소를 공유하는 인스턴스만 같은 키를 사용합니다. GPU 예약 서비스는 `nvidia-smi`로 장치를 탐색합니다. 명령이 없거나 실패하면 해당 조회에서 승인할 후보가 없습니다.

기동마다 `java_instance`에 새 UUID와 호스트명, OS PID와 프로세스 시작 시각을 기록합니다. 호스트명 확인이 불가능하면 추적용으로 `unknown`을 저장합니다. Linux에서는 읽을 수 있는 부팅 ID와 PID 네임스페이스도 기록합니다. 기존 행은 보존합니다. 기동 시 GPU 장치나 드라이버는 요구하지 않습니다. [동일 호스트 복구](../decisions/ADR-089-local-execution-recovery.md)와 [기동 시 1회 미시작 임대 회수](../decisions/ADR-097-starting-recovery.md), 독립 실행과 주기적 감시는 후속 구현 대상입니다.

`app.stage-execution.plugin-logging`은 `level`(`INFO`), `max-file-size-mib`(`100`), `max-total-size-mib`(미지정)를 바인딩합니다. 레벨은 `DEBUG`, `INFO`, `WARNING`, `ERROR`, `CRITICAL` 중 하나를 선택합니다. 파일별 한도는 양의 정수이며 총한도를 지정하면 파일별 한도 이상이어야 합니다. 요청 전달, 로그 분할과 보존 정책은 Supervisor 구현 단계에서 적용합니다. [플러그인 로그 설계](../plans/backend/python-plugin-stage-design.md#플러그인-로그-처리)

작업 폴더에는 시도별 request.json·result.json·입력 복사본과 원시 출력이 남습니다. 확정 아티팩트 파일은 별도 ArtifactStorage에 등록되므로 두 저장 위치를 혼동하지 않습니다. 자동 정리는 미구현이며 운영에서 보관 정책을 정해야 합니다. stdout/stderr DB 보관은 각각 max-log-bytes로 제한합니다. 스크립트는 자식 작업을 기다린 뒤 종료하고 백그라운드 작업을 남기지 않아야 합니다.

동기 API 앞단의 프록시·클라이언트 제한 시간은 실제 작업 길이에 맞게 운영에서 설정해야 합니다. 통신 실패 시 실행 목록으로 결과를 확인합니다. JVM 강제 종료·DB 장애 시 RUNNING 상태가 남을 수 있으며 자동 복구·스케줄러·취소 API는 이번에 추가하지 않았습니다. 재시도는 새 실행이며 중복 실행 방지 키는 제공하지 않습니다.

Java 21에서 관련 백엔드 24개 테스트를 통과했습니다. Linux 환경에서는 /tmp에 준비한 JDK21·Maven·프록시/시스템 CA 설정을 사용하고 기존 bin/start-local-backend.sh로 local 8080 서버를 기동했습니다. V35·local seed 적용과 health UP을 확인했습니다. 실제 API로 확인용 데이터셋·파일·고정 버전과 파일 복사 스테이지를 생성해 실행 성공·출력 아티팩트·기록 조회를 확인했습니다. 기존 앱 리스너는 없어 종료한 프로세스는 없으며, 운영 DB는 변경하지 않았습니다.

### 업무 입력 준비와 실행 출력 한도

`application.yaml`의 기본값은 다음과 같습니다. 두 설정은 바인딩할 때 양수인지 확인합니다. [ADR-110](../decisions/ADR-110-input-preparation-and-access.md)

```yaml
app:
  stage-execution:
    input-preparation-timeout: PT30M
  storage:
    artifacts:
      max-output-file-size: 10GB
```

학습·추론의 PREPARING 기한 적용과 실행 출력 파일당 한도 적용은 후속 단계에서 구현합니다. 적용 후 PREPARING 최초 진입 시 DB에 기한을 저장하며 GPU STARTING에는 `preparation-timeout`을 사용합니다. 출력 파일당 한도는 예상 최대 모델 크기에 맞게 조정합니다. 운영자는 입력 루트 마운트와 서비스 계정 읽기 권한을 구성합니다. 향후 STARTING 입력 복사 중 접근 오류가 발생하면 작업 실패와 임대 반납을 확정합니다. [ADR-111](../decisions/ADR-111-processor-access.md)

### Linux GPU 실행 그룹 운영 조건

WSL Ubuntu 22.04의 systemd 249는 `systemd-run --expand-environment=no`를 지원하지 않습니다. 별도 Debian 13 WSL에서 systemd 257, 사용자 D-Bus, JDK 21과 비특권 사용자 관리자를 준비해 실제 CUDA 실행과 JVM 강제 종료 후 재기동 복구를 검증했습니다. WSL에서 `nvidia-smi`가 기본 PATH에 없으면 Java 서비스의 실행 경로에서 `/usr/lib/wsl/lib/nvidia-smi`를 찾을 수 있도록 배포 환경을 구성해야 합니다. 상세 결과는 [GPU 구현 계획](../plans/gpu-execution-implementation-plan.md)의 GPU-16 기록을 참고합니다.

다음은 JVM이 신규 GPU 시도에 사용할 실행 그룹을 선택하는 Spring 설정입니다. Java가 감지한 OS와 호환되는 그룹만 선택합니다. 종료 유예와 OS 명령 제한은 양수 Duration입니다. [ADR-104](../decisions/ADR-104-execution-group-settings.md)

```yaml
# application.yaml
app:
  stage-execution:
    process-group:
      mode: AUTO
      termination-grace-period: PT10S
      command-timeout: PT10S
```

```yaml
# application-prod.yaml
app:
  stage-execution:
    process-group:
      mode: SYSTEMD
```

local은 공통 `AUTO`를 상속해 Linux에서 `SYSTEMD`, Windows에서 `WINDOWS_JOB`을 선택합니다. prod는 `SYSTEMD`를 기본으로 사용합니다. 명시한 모드와 OS가 일치할 때만 그룹을 선택합니다. 운영 그룹 제어를 구현하면 `command-timeout`은 OS 명령 응답 대기 제한에 적용하며, stop은 종료 유예시간을 더한 기본 20초까지 대기합니다. 실행 호스트와 DB는 UTC 기준 시계를 동기화합니다. 아래 명령의 `TimeoutStopSec=10s`는 `PT10S`를 변환한 예시입니다. 기존 그룹을 복구할 때는 시도에 저장된 OS와 그룹 유형을 사용합니다. [ADR-105](../decisions/ADR-105-gpu-finalizing.md)

[ADR-103](../decisions/ADR-103-os-execution-groups.md)의 실행 경로가 구현됐습니다. Linux 실장비 검증은 대기 중입니다. 운영 기준은 cgroup v2, systemd 254 이상(`--expand-environment=no` 사용), 전용 비특권 계정과 해당 계정의 사용자 서비스 관리자입니다. 관리자는 예를 들어 `loginctl enable-linger image-ai`로 [로그아웃 후에도 사용자 관리자를 유지](https://www.freedesktop.org/software/systemd/man/latest/loginctl.html)합니다. Java도 해당 계정의 사용자 서비스로 자동 재기동하며 백엔드 재시작 시 사용자 관리자 전체를 중지하지 않습니다.

GPU 실행과 복구에는 같은 호스트의 `nvidia-smi`, GPU 접근 권한, 동일한 `work-root-key`에 연결된 영속 작업 경로가 필요합니다. `app.stage-execution.recovery-interval` 기본값은 PT5S입니다. Windows Job은 로컬 테스트용이며 핸들 없는 자식의 종료를 증명할 수 없으면 임대를 보존합니다.

로컬 백엔드 콘솔에서 `[실행]`으로 검색하면 학습 접수부터 결과 저장까지의 DEBUG 로그가 보입니다. `trainingRunId`에서 시작해 `pipelineRunId`, `stageRunId`, `processorRunId`, `attemptId` 순으로 연결된 ID를 따라갑니다. `inputs`와 `outputs`는 포트별 아티팩트 ID입니다. GPU 임대 반납 시 `FINALIZING`이면 출력 등록이 남아 있으므로 마지막 학습 상태 동기화의 `SUCCEEDED` 또는 `FAILED`를 확인합니다.

| Spring 설정 | 기본값 | 동작 |
| --- | --- | --- |
| `app.stage-execution.recovery-interval` | `PT5S` | 복구 작업 종료 후 다음 점검까지 대기하는 시간. GPU 대기 큐에 미할당 작업이 있으면 다른 JVM의 반납 등 놓친 가용 신호도 확인 |
| `app.stage-execution.recovery-log-interval` | `PT5S` | `[스케줄러]` DEBUG 요약 출력의 최소 간격. `PT0S`이면 매 주기 출력 |

첫 점검 종료 시 한 번 출력하고 이후에는 설정한 출력 간격이 지난 첫 주기 종료 시 누적 요약을 출력합니다. 예를 들어 출력 간격만 `PT1M`으로 늘리면 복구 주기는 유지됩니다. 요약에는 집계한 주기 수, 중단된 주기 수, 대기 시간을 제외한 총 작업 시간, GPU·Docker·스테이지·파이프라인·학습·추론 점검 건수와 스케줄러가 반납한 GPU 임대 건수가 표시됩니다. 같은 작업을 여러 주기에서 확인하면 매번 점검 건수에 포함합니다. 개별 실행 상태 변경과 경고는 요약 간격과 무관하게 기록합니다.

서비스 계정에 GPU 장치와 작업·입력·저장 경로 접근 권한을 부여합니다. Java와 작업 서비스가 동일한 영속 작업 경로를 볼 수 있어야 합니다. 별도 셸이나 환경 변수 주입 없이 서버가 관리하는 절대 경로와 UUID만 인자로 전달합니다. 시스템 전체 서비스 관리자에 대한 제어 권한은 부여하지 않습니다. 이 구성은 신뢰된 플러그인 전용입니다.

```sh
systemd-run --user --unit=image-ai-11111111-1111-4111-8111-111111111111.service \
  --service-type=exec --expand-environment=no \
  --property=Restart=no --property=KillMode=control-group \
  --property=SendSIGKILL=yes --property=TimeoutStopSec=10s \
  --working-directory=/srv/image-ai/stage-runs/run-id/attempt-id \
  /opt/image-ai/venv/bin/python /srv/image-ai/stage-runs/run-id/attempt-id/plugin_supervisor.py \
  --entry /opt/image-ai/plugins/entry.py --attempt-id attempt-id \
  --group-id 11111111-1111-4111-8111-111111111111

systemctl --user show image-ai-11111111-1111-4111-8111-111111111111.service \
  -p LoadState -p ActiveState -p SubState -p Job -p MainPID -p ControlGroup
```

종료 요청이 DB에 확정된 경우에만 해당 시도에 `systemctl --user stop image-ai-11111111-1111-4111-8111-111111111111.service`를 사용합니다. 실행 파일과 인자는 예시입니다. [시작 차단 및 종료 확인](../plans/backend/gpu-lease-design.md#os-실행-그룹)을 생략하지 않습니다. 관리자 또는 cgroup v2에 접근할 수 없으면 신규 실행을 보류하고 기존 예약은 확인 전까지 유지합니다. Windows 개발 환경은 동일 세션에서 Job Object 멤버 PID만 조회합니다.

## 동일 서버의 프로세서 병렬 실행 — 2026-12-02

`application.yaml`에서 두 풀의 한도를 바인딩합니다. [ADR-106 실행 풀 분리](../decisions/ADR-106-processor-gpu-pools.md)는 후속 단계에서 구현합니다.

```yaml
app:
  stage-execution:
    max-parallel-processors: 2
    max-parallel-gpu-jobs: 1
```

두 값은 JVM별 양의 정수입니다. 풀 분리 후 프로세서 풀은 준비와 결과 등록을 담당하고 GPU 작업 풀은 실제 실행과 감시를 담당합니다. 여러 장치를 동시에 사용할 경우 GPU 작업 풀 한도를 조정합니다. 장치별 독점 임대는 그대로 적용합니다. 현재 실행은 `max-parallel-processors`를 사용하는 단일 풀로 처리합니다.

app.stage-execution.max-parallel-processors를 application.yaml에 추가했으며 기본값은 2입니다. 한 JVM의 모든 스테이지 실행이 같은 제한된 풀을 사용합니다. 1이면 순차 실행합니다. 변경 적용에는 서버 재기동이 필요합니다. GPU 하나를 공유하거나 메모리 사용이 큰 환경은 실제 자원에 맞게 값을 정합니다. 스테이지를 다른 서버로 나누어 실행하지 않습니다.

추가 DB migration·권한·프런트 의존성은 없습니다. Python timeout은 각 작업이 시작한 뒤 프로세스에 적용되며 공유 풀의 큐 대기는 포함하지 않습니다. 첫 실패가 발생해도 이미 제출된 작업이 끝날 때까지 동기 요청이 유지될 수 있습니다. 트랜잭션은 작업 스레드별로 열고 요청자 인증은 명시적으로 전달합니다. 분산 워커나 자동 복구 설정은 추가하지 않았습니다.

병렬 조정자 검증은 StageExecutionCoordinatorTest 3개와 StageExecutionTest 9개 총 12개가 통과했습니다. 실제 Python 분기 시작 장벽과 깊은 합류의 커밋 순서를 확인했습니다. Linux의 /tmp JDK21·Maven을 사용해 기존 bin/start-local-backend.sh로 local 서버를 기동했으며 /api/health UP을 확인했습니다. 기존 앱 리스너는 없었고 DB 스키마 변경·운영 적용은 없습니다.

## 모듈 manifest.yaml 등록 — 2026-12-04

V36은 processor.family_id와 processor_version.module_id/module_version을 추가하고 공간별 계열·계열 내 모듈/배포 버전 유일 제약을 만듭니다. 기존 자료는 NULL을 허용하며 UUID·실행 환경·스테이지 참조는 변경하지 않습니다. 운영 적용은 기존 백업·마이그레이션 절차를 따릅니다.

app.stage-execution.plugin-root(기본 ./plugins) 아래 버전 폴더에 manifest.yaml과 코드·리소스를 배치합니다. 등록 요청의 codeRef는 루트 기준 상대경로입니다. 폴더를 추가해도 루트가 같으면 설정 변경과 재기동이 필요 없습니다. 새로운 배포물·버전은 새 폴더와 code-ref로 준비하고 사용 중인 공개 배포물을 덮어쓰지 않습니다. 활성 공간 운영자가 processor:catalog:register 권한으로 POST /api/processors/register에 workspaceId·codeRef·runtimeRef를 지정합니다. 등록 UI와 기동 자동 탐색은 제공하지 않습니다.

실행 환경은 등록 요청에서 명시해 DB runtime_ref에 저장합니다. 네이티브 모드는 app.stage-execution.runtimes에서 대응하는 executable을 찾습니다. Docker 모드는 이미지 루트 아래에 사전 등록한 이미지의 태그 또는 다이제스트를 포함하는 상대 참조를 사용합니다. manifest.yaml의 runtimeRef는 생략 가능하며, 있어도 참고값으로만 읽고 선택에 사용하지 않습니다. 등록한 DB 환경이 잘못됐을 때 매니페스트로 자동 대체하지 않습니다. 새 환경을 적용하려면 새 프로세서 버전으로 등록합니다.

common R__12는 processor:catalog:register 권한만 추가하며 local 전용 seed가 admin에 부여합니다. local에는 최상위 manifest.yaml이 있는 이미지 회전 샘플을 새 UUID로 등록합니다. 기존 복사 예시가 있는 DB는 해당 버전을 DRAFT로 전환해 참조를 보존하며 실행 대상에서 제외합니다. 이미 local 예시가 등록된 공간에 같은 모듈을 등록하면 409가 정상입니다.

ProcessorManifestTest 4개와 StageExecutionTest 9개 총 13개를 Java 21에서 통과했습니다. DB 환경 우선으로 실제 Python 실행, 등록 이후 파일 변경에도 DB 정의 유지, 버전별 새 UUID, 중복·잘못된 YAML·진입점 이탈·권한을 확인했습니다. 운영 DB에는 적용하지 않았습니다.

Linux에서 기존 bin/start-local-backend.sh로 local 서버를 기동하고 V36과 관련 seed 적용, GET /api/health의 UP 응답을 확인했습니다. 기동 전 기존 앱 리스너는 없었습니다.

## 공통 Python 실행기와 이미지 회전 — 2026-12-04

JAR에는 /python/plugin_runner.py가 포함되며 Java가 시도 폴더로 복사해 실행합니다. 운영 배포 시 공통 실행기 경로를 별도 설정할 필요가 없습니다. 플러그인은 배포 폴더에서 import합니다. 계약 1 직접 실행은 지원하지 않으므로 해당 플러그인은 run(inputs, parameters, work_directory) 규약과 contractVersion "2"로 새 버전을 등록해야 합니다. 기존 공개 버전의 코드·DB 정의를 수정하지 않습니다.

이미지 회전 샘플의 배포 매핑은 local/image-rotate-v1 → ./plugins/local/image-rotate-v1입니다. DB `runtime_ref`는 `local-python`입니다. Windows에서 백엔드의 네이티브 실행 테스트는 사용자 홈의 Anaconda `img-ai-py311` 환경을 사용하며 다른 OS의 테스트는 `python3`를 사용합니다. 동일 실행파일에 의존성을 사전 설치합니다. 서버가 패키지를 자동 설치하지 않습니다.

```powershell
# Windows, 저장소 루트 기준
$python = Join-Path $HOME 'anaconda3\envs\img-ai-py311\python.exe'
& $python -m pip install -r backend/plugins/local/image-rotate-v1/requirements.txt -r backend/plugins/local/image-classification-train-v1/requirements.txt
& $python -m unittest discover -s backend/src/test/python -v
```

새 DDL은 없으며 local repeatable seed로 회전 샘플과 포트의 설명·필수 여부를 반영합니다. 샘플 종류는 하나이고 각 local 공간에서 사용할 수 있도록 공간별 UUID가 있습니다. 오래된 복사 샘플을 참조하는 정의·실행 이력은 삭제하지 않습니다. DB 실행환경 우선 정책과 등록 시점 스냅샷을 유지합니다.

샘플과 공통 실행기는 Python 3.10 이상을 기준으로 합니다. 이 환경의 Python 3.12/Pillow 12.3에서 실제 이미지 회전과 공통 실행기를 확인했습니다. Java 21 관련 테스트 17개와 Python unittest 4개가 통과했습니다. 이 Cloud 환경에서 Mockito 자동 연결이 불가해 Maven 실행에 `-DargLine=-javaagent:/workspace/.m2/repository/org/mockito/mockito-core/5.23.0/mockito-core-5.23.0.jar`를 지정했으며 프로젝트 빌드 설정은 변경하지 않았습니다.

기존 local 앱 프로세스를 종료하고 bin/start-local-backend.sh로 8080 서버를 다시 기동했습니다. GET /api/health의 UP 응답과 관리자 카탈로그의 images → rotated 회전 샘플, 기존 복사 샘플의 제외를 실제 API로 확인했습니다. 운영 DB에는 적용하지 않았습니다.

## 모델 학습 — 2026-12-14

V39는 model_training_run을 추가하며 common R__13_model_training_permissions는 model:training:run/read를 등록합니다. local R__local_zz_model_training_permissions는 admin에 두 권한을 부여합니다. 운영 역할에는 기존 스테이지 실행/조회·정의 조회, 데이터셋 버전 조회, 아티팩트 read/create/update도 필요합니다.

application.yaml의 app.training.max-concurrent-runs 기본값은 2입니다. 기존 app.stage-execution의 작업 경로·런타임·플러그인 루트·프로세서 제한·로그 한도를 재사용합니다. 학습 스테이지는 외부 images/labels 입력과 model 출력을 갖는 같은 공간의 공개 버전이어야 합니다. 매개변수와 실제 학습 알고리즘은 그 스테이지가 정의합니다. 이 변경은 기본 학습 알고리즘·학습 스테이지를 자동 등록하지 않습니다.

라벨 입력은 접수 시 아티팩트로 복사되므로 DB와 기존 아티팩트 루트를 함께 백업합니다. 기존 라벨 버전을 덮어써도 이미 접수된 파일은 보존합니다. 이미지 버전이 실행 전에 이용 불가해지면 해당 실행은 실패로 기록합니다. 큐·진행 작업은 현재 JVM에 있으며 재기동 시 자동 복구하지 않습니다. QUEUED/RUNNING 기록은 운영자가 결과·실제 작업 상태를 확인해야 합니다. 취소 API와 자동 재시도는 없습니다.

2026-12-14 검증: Java 21 관련 테스트 21개, 프런트 테스트 3개와 npm build가 통과했습니다. 이전 브랜치의 잔여 target 리소스를 제거한 뒤 현재 소스로 다시 빌드했습니다. Maven/JDK는 /tmp에 준비했고 기존 bin/start-local-backend.sh를 사용했습니다.

기존 로컬 DB의 브랜치별 migration 이력을 변경하지 않도록 /tmp/model-training-preview.yaml을 spring.config.additional-location으로 적용해 ./data/model-training-preview 아래 별도 app/audit/catalog/archive H2 DB와 파일 루트로 기동했습니다. V39와 권한 seed 적용을 확인했습니다. 프로젝트 시작 스크립트나 기존 DB 파일은 변경·삭제하지 않았습니다. 임시 Maven 래퍼가 spring-boot.run.jvmArguments로 추가 설정 위치만 전달합니다.

Chromium headless에서 이미지 버전별 연관 라벨 필터·미입력 차단·선택 초기화, 202 접수 후 이력 이동·성공 갱신·상세 다운로드·재조회를 확인했습니다. 검증용 Python은 입력 연결 검사만 수행하며 실제 모델 학습이나 성능 검증이 아닙니다. 모듈·공개 스테이지·데이터셋·실행은 별도 미리보기 저장소에만 만들고 제품 소스·seed에 테스트 카탈로그를 추가하지 않았습니다. 운영 DB에는 적용하지 않았습니다.

## 모델 추론 실행

- 새 추론 화면 배포 시 app V64를 먼저 적용한다. 사용자에게 pipeline:definition:read 권한이 필요하다. 파이프라인 접수 이후 실행은 공통 엔진이 관리하며 추론 풀 크기는 입력 준비와 기존 단일 스테이지 실행에 적용된다.

- app V40으로 `model_inference_run`, `model_inference_input`을 생성한다. DDL은 migration, 권한 DML은 common `R__14_model_inference_permissions.sql`, local admin 연결은 `R__local_zz_model_inference_permissions.sql`로 분리한다. 운영 역할에 권한을 자동 연결하지 않는다.
- `application.yaml`의 `app.inference.max-concurrent-runs: 2`가 추론 실행 풀의 동시 실행 개수다. 학습 실행 풀과 독립이며 스테이지 내부 프로세서 병렬도는 기존 설정을 사용한다.
- 기존 DB 접속·외부 YAML·실행 환경 배포 설정을 그대로 사용한다. 선택할 추론 스테이지는 공개 상태여야 하고, 해당 플러그인과 런타임이 서버에 배포되어 있어야 한다. 학습 모델 등의 입력 아티팩트는 AVAILABLE이어야 한다.
- 큐는 프로세스 메모리에 있으므로 중단 후 자동 복구·재시도는 없다. 실행 중 조회는 업무 상태를 표시하고 최종 로그·산출물은 엔진 완료 후 제공한다.

2026-12-14 검증 기록:

- Java 21에서 ModelInferenceTest 4개 통과: 사용자 정의 포트·필수/선택, 동일 입력 대기열, 이미지/파일 분리, 입력 FK 삭제 보호, 모델 아티팩트, 산출물 다운로드, 실패 로그, 권한·공간 격리.
- 기존 ModelTrainingTest 4개·StageExecutionTest 10개도 통과했다. 추론 테스트를 포함한 관련 백엔드 검증은 총 18개다.
- `npm run build --prefix frontend` 성공. 추론 클라이언트 테스트 3개 통과, 학습·추론 테스트 파일의 병행 실행도 통과했다.
- headless Chromium에서 스테이지 우선 폼 생성, 필수/선택 입력, 입력 종류·스테이지 변경 시 연결 해제, 학습 결과 아티팩트 선택, HTTP 202 후 이력 이동·성공 갱신, 4개 내부 컬럼 경계 핸들, 상세 연결·로그·다운로드 및 직접 새로고침을 확인했다.
- Linux 표준 `bin/start-local-backend.sh`로 기존 앱을 재시작하고 GET `/api/health`의 UP을 확인했다. 앞선 작업의 별도 local 미리보기 DB·외부 YAML을 재사용해 V40을 적용했으며, 기존 기본 로컬 DB를 삭제하거나 수정하지 않았다.
- 브라우저 실행 fixture는 무시되는 미리보기 저장소의 입력 연결 검사용 Python 모듈이다. 실제 모델 정확도나 분류·탐지 알고리즘의 검증을 의미하지 않으며, 소스·seed에 샘플 추론 알고리즘을 추가하지 않았다.

## 이미지 분류 학습·추론·평가

2026-12-15, 사용자 과제 1~4 구현. [계약·출처·검증](../plans/backend/model-classification-workflow.md), [ADR-069](../decisions/ADR-069-image-classification-workflow.md).

- 로컬 Docker 모드에서 `local/image-classification-infer-v1`은 `pytorch:torch251-cu124-v1`, `local/image-classification-evaluate-v1`은 scikit-learn을 포함한 `pytorch-sklearn:torch251-cu124-v1`을 사용한다. 두 이미지를 [빌드 절차](../../backend/script/docker/README.md)에 따라 `image-ai` 루트에 미리 등록한다. 두 프로세서의 기본 장치는 CPU다. 네이티브 학습 예제 `local/image-classification-train-v1`은 `local-python`을 유지한다.
- 기존 local DB는 app 공통 V66 이후 local seed `V67__classification_docker_runtimes.sql`이 기본 두 공간의 추론·평가 샘플 중 ID·모듈·코드 경로가 일치하고 `runtime_ref`가 `local-python`인 행만 이관한다. 신규 DB는 뒤이어 실행되는 로컬 반복 seed에서 같은 값을 등록한다. 기존에 다른 이미지로 지정한 값과 운영 DB는 유지한다. 아직 첫 스테이지가 접수되지 않은 RUNNING 실행은 복구 시 변경된 값을 사용할 수 있다.
- [PyTorch 학습 샘플](../../backend/plugins/local/image-classification-train-torch-v1/manifest.yaml)은 local 전용 `R__local_zz_torch_training.sql`이 등록한다. Docker 모드에서 `codeRef=local/image-classification-train-torch-v1`, `runtimeRef=pytorch:torch251-cu124-v1`을 사용한다. [학습 의존성](../../backend/plugins/local/image-classification-train-torch-v1/requirements.txt)은 Pillow와 torch다. 기본 `device=cuda`에는 GPU 지원 PyTorch와 할당된 GPU가 필요하다. CPU로 실행하려면 스테이지의 프로세서 설정에서 `device=cpu`를 지정한다. CPU 전용 정책을 선택해도 매개변수는 자동으로 바뀌지 않는다.
- 네이티브 CPU 실행에서 공통 Runner는 플러그인을 불러오기 전에 자신의 `CUDA_VISIBLE_DEVICES`를 빈 문자열로 설정한다. 네이티브 GPU는 임대 UUID를 사용한다. Docker는 컨테이너 생성 시 GPU 할당을 결정하며 Runner가 장치 설정을 덮어쓰지 않는다.
- local 전용 `R__local_zz_image_classification.sql`은 공통 공간 두 곳에 프로세서·버전·포트·스테이지·연결·공개 버전을 등록한다. 이미 있는 행/공개 버전을 덮어쓰지 않는다. 새 DDL이나 기동 스캔은 없다. 운영에는 자동 등록하지 않으며 운영자는 해당 배포 경로·실행 환경을 준비하고 기존 매니페스트 등록/스테이지 저장·공개 API로 등록한다.
- 운영 Python에 모듈별 requirements.txt를 설치해야 한다. 학습/평가는 Pillow·NumPy·scikit-learn, 추론은 Pillow·NumPy를 사용한다. 코드가 실행 중 pip 설치나 외부 모델 다운로드를 수행하지 않는다. 이번 검증 환경은 Pillow 12.3.0, NumPy 2.3.5, scikit-learn 1.8.0이다.
- 예측/지표 JSON 조회는 5MB 이하이며 기존 파일 다운로드는 유지한다. 취소·로그 전문·서버 중단 복구·GPU 작업 제한은 추가하지 않았다.

저장소 루트에서 검증합니다. Windows PowerShell에서는 아래 `python3`를 위에서 지정한 `& $python`으로 바꿉니다.

```bash
python3 -m pip install -r backend/plugins/local/image-classification-train-v1/requirements.txt
python3 backend/src/test/python/collect_digits.py backend/target/ml-digits
python3 -m unittest discover -s backend/src/test/python -p 'test_classification_plugins.py'
mvn -f backend/pom.xml test -Dtest=ClassificationWorkflowTest,ModelTrainingTest,ModelInferenceTest,StageExecutionTest,ProcessorManifestTest
node frontend/test/model-training.test.cjs
node frontend/test/model-inference.test.cjs
npm run build --prefix frontend
```

수집 스크립트는 최초 UCI 원본 ZIP을 내려받고 이후 파일을 재사용한다. ClassificationWorkflowTest는 수집 파일이 없으면 안내와 함께 건너뛰므로 실제 이미지 검증 시 반드시 먼저 수집한다. Python 플러그인 테스트 및 브라우저 테스트에는 수집 이미지와 위 Python 의존성이 필요하다. 원본 ZIP/PNG는 target 아래에만 두며 Git에 포함하지 않는다.

local 백엔드와 Vite preview를 실행한 뒤 Playwright가 설치된 환경에서 다음처럼 브라우저 흐름을 재현한다. 이 테스트는 local admin으로 테스트 데이터셋·라벨·학습·추론·평가 잡을 새로 생성한다. 두 서버의 포트는 local.settings.ps1을 읽는다.

```bash
node frontend/test/classification-workflow.e2e.cjs
# Playwright를 외부 도구 경로에서 사용할 때:
node frontend/test/classification-workflow.e2e.cjs /path/to/node_modules/playwright
```

실제 실행한 검증:

- Java 21에서 관련 백엔드 23개 통과. 라벨 처리 추출 정리 후 영향받는 학습/전체 흐름 5개를 재실행해 통과했다. JSON 오류 변환 수정 후 실제 전체 흐름도 재확인했다.
- Python 실제 분류 5개, 프런트 학습 3·추론 4개 통과, TypeScript/Vite 빌드 성공.
- 실제 400장 수집·API 등록과 headless Chromium의 학습→모델 목록/선택→추론→원본 이미지 모달/필터→평가/재조회 통과. validation 정확도 96.67%, 독립 test 정확도 82.00%, macro F1 0.8075.
- Cloud 검증에는 기본 DB를 유지한 채 외부 YAML(`/tmp/ml-preview.yaml`)로 별도의 `backend/data/ml-classification-preview/` DB·파일·실행 경로를 지정했다. 표준 Linux 시작 스크립트와 spring.config.additional-location을 사용했으며 프로젝트에 환경 변수 설정을 추가하지 않았다. 브라우저 산출물은 backend/target/ml-*.png와 ml-workflow-result.json에 저장했다.

최종 코드로 Linux 표준 백엔드 시작 스크립트를 재실행하고 `/api/health`의 UP을 확인했다. 재시작 뒤 기존 추론 100행·원본 이미지 디코딩·모달 이전/다음·Escape 닫기·평가 지표 조회도 headless Chromium에서 다시 확인했다.

## V53 파이프라인 실행 저장 구조

app DB 마이그레이션 V53은 파이프라인 실행·입력·출력 테이블과 stage_run 연결 컬럼을 추가합니다. 새 서버 시작 전에 기존 Flyway 적용 상태와 백업을 확인합니다. 기존 독립 스테이지 행의 연결 컬럼은 NULL로 유지합니다. 별도 설정값은 추가하지 않습니다.

## GPU 실행 감시 복구

백엔드 갱신 시 앱 DB에 V56을 적용합니다. Windows에서는 진행 중인 시도가 끝날 때까지 예약 당시 Python 실행 파일과 작업 디렉터리를 유지합니다. V56 이전 Windows 시도는 백엔드에서 `python` 명령을 실행할 수 있어야 합니다. 조회 실패 시 임대를 유지하므로 실행 경로를 복구한 뒤 다음 감시 주기를 확인합니다.

## 아티팩트 계통 적용

app V65로 출처 테이블과 인덱스를 생성한 뒤 app 공통 seed V66으로 기존 실행 참조를 이관한다. 이전 버전의 실행기가 출처 없이 새 출력을 기록하지 않도록 실행을 마친 후 배포한다. 기존 파일 이동이나 환경 설정 추가는 없다. 이관 시점에 확인한 원본명은 BACKFILL로 구분한다. 복수 후보와 단순 재사용만 있는 항목은 출처 미확인으로 유지한다. [설계와 검증](../plans/backend/artifact-provenance.md)을 참조한다.
