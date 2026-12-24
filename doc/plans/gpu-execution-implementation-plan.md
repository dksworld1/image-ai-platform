# GPU 임대 및 실행 복구 구현 계획과 인수인계

- 종류: 작업계획·진척 기록
- 작성일: 2026-12-24
- 갱신일: 2026-12-25
- 설계 상태: ADR-079~113 중 유효한 결정 채택
- 구현 상태: GPU 실행·복구 및 학습·추론 연결 구현. 전체 회귀와 Debian WSL 실제 CUDA·JVM 강제 종료 복구 검증 완료.
- 작업 방식: 사용자 요청에 따라 단계별 모델·추론 수준 선택 계획을 폐기했습니다. 기존 자동 위임 계획을 재개하지 않습니다.
- 관리 기준: 작업 순서와 검증 결과는 이 문서에서 관리합니다. 상세 규칙은 각 작업에 연결한 설계서와 최신 ADR을 따릅니다.

## 다음 세션에서 시작할 곳

| 항목 | 마지막으로 확인한 내용 |
|---|---|
| 다음 작업 | 운영 Linux 배포 시 서비스 계정·스토리지·GPU 접근과 V53 적용 및 DB 커밋 내구성 확인 |
| 병행 작업 | 없음 |
| 마지막 완료 | 2026-12-25 전체 회귀 265건 통과. 실패·오류·건너뜀 0건. 프런트엔드 타입 검사·빌드 통과 |
| 작업 위치 | `f-label-ml`, HEAD `c5fed55` 이후 파이프라인 실행 변경은 작업 트리에 있음 |
| 이어받을 변경 | 시작 전에 `git status --short`로 실제 상태 확인. 기존 로컬 DB 접속 설정 변경은 이 작업과 무관하므로 보존 |
| 중단 사유·미검증 | Debian 13 WSL 검증 완료. 실제 운영 호스트와 Windows Job 핸들 없는 Worker 종료 여부는 별도 확인 |
| 첫 검증 | 운영 호스트에서 GPU-16A의 cgroup v2·systemd 사용자 관리자·GPU 접근 조건 확인 |

**다음 대화에 붙여 넣을 요청**

> `doc/plans/gpu-execution-implementation-plan.md`를 읽고 마지막 기록과 실제 작업 트리를 대조한 뒤 첫 미완료 작업부터 구현해줘. 중단된 변경이 있으면 먼저 검증하고 이어서 진행해. 작업 단위마다 이 문서의 상태와 검증 근거, 다음 행동을 갱신해줘.

### 중단과 재개 규칙

1. 저장소 루트에서 아래 명령으로 기준 커밋, 스테이징된 변경, 미추적 파일을 함께 확인합니다. 직전 기록의 커밋을 체크아웃하거나 작업 트리를 초기화하지 않습니다.

   ```powershell
   git status --short --branch
   git log -1 --oneline
   git diff --stat
   git diff --cached --stat
   ```

2. **코드를 바꾸기 전** 작업 ID와 A/B 중 시작할 항목, 대상 파일, 첫 검증을 위 표에 기록하고 아래 진행표를 `진행 중`으로 바꿉니다. 예를 들어 GPU-01A가 끝나면 다음 작업은 GPU-01B입니다. 해당 행의 선행 작업과 연결된 절부터 읽습니다. 전체 설계 검토를 처음부터 반복할 필요는 없습니다.
3. **A 또는 B가 끝날 때마다** [작업 이력](#작업-이력)에 한 줄을 추가하고 위 표를 갱신합니다. 세션 종료 직전까지 기록을 미루지 않습니다. 마이그레이션 파일 작성과 실제 DB 적용 여부, 코드 작성과 실행 검증 여부를 따로 기록합니다.
4. 예고 없이 중단됐다면 마지막 기록 이후의 diff와 새 파일 내용을 먼저 확인합니다. 테스트 결과가 남지 않았다면 해당 범위만 다시 실행합니다. 이미 적용한 Flyway 버전은 DB 이력과 비교하고 적용된 SQL을 덮어쓰지 않습니다. 중단 중인 서버나 실행이 있으면 대상 ID와 상태부터 확인합니다.
5. 검증을 수행할 환경이 없으면 `검증 대기`로 남기고 사유와 재현 명령을 적습니다. 독립된 작업은 계속할 수 있습니다. 전체 완료는 미검증 항목과 구분합니다. 커밋·푸시는 별도 요청이 있을 때만 수행합니다.

## 현재 기준선

- 이미 구현된 부분은 V26 아티팩트, V35 스테이지 실행 이력, V39·V40 학습·추론 접수, Java 직접 실행, JVM 내부 병렬 풀, Python 계약 2와 `result.json` 원자 저장입니다. 기존 동작을 회귀 검증에 사용합니다.
- 작성 당시 app 마이그레이션 최고 번호는 V47입니다. 실제 작업 직전에 다시 확인합니다. 기존 실행 이력에는 새 GPU 식별자가 없으므로 신규 복구 대상과 구분합니다.
- [GPU 임대와 실행 복구](backend/gpu-lease-design.md), [입력 준비와 후속 실행](backend/pipeline-stage-dispatch.md), [Python 실행 계약](backend/python-plugin-stage-design.md), [운영 설정](../operations/deployment.md)이 구현 기준입니다. [현재 API](../api/api.md)와 [현재 아키텍처](../architecture/architecture.md)는 실제 변경과 함께 갱신합니다.
- 기존 CPU 실행은 유지합니다. CPU 전용 장애 복구, GPU 메모리 분할 임대, 원격 강제 종료, 무중단 배포, 실행을 시작한 플러그인의 자동 재실행은 이번 범위에서 제외합니다.

## 진행표

상태는 `미착수 → 진행 중 → 검증 대기 또는 완료`로 기록합니다. A와 B는 각각 재개 가능한 작업입니다. 아래 번호가 기본 순서이며 선행 열은 직접 의존하는 작업입니다. 한도에 맞춰 한 번에 한 항목만 지시해도 됩니다.

| ID | 작업 | 선행 | 상태 | 마지막 검증·남은 항목 |
|---|---|---|---|---|
| GPU-01 | Spring 설정과 실행 환경 | 없음 | 완료 | 기본값·한도·OS 선택·조정자 통과 |
| GPU-02 | JVM·장치·임대 저장 구조 | 01 | 완료 | 동일 UUID 동시 등록, 중복 임대 차단, JVM 등록과 V47→50 이력 보존 확인 |
| GPU-03 | 실행·업무 이력 확장과 매핑 | 02 | 완료 | A·B 이력 왕복·PREPARING·원본 참조 제약·CPU 회귀 통과 |
| GPU-04 | 장치 등록과 초기 전량 예약 | 02, 03 | 완료 | 장치 탐색·두 연결 3종 경합·일괄 롤백·잠금 후 DB 시각 확인 |
| GPU-05 | 상태 전이·기한·권한 | 04 | 완료 | 권한 회수·실제 복사·접근 오류·체크섬 불일치·기한 경계·미시작 임대 정리 검증 |
| GPU-06 | Python Runner와 Supervisor | 01 | 완료 | Python 3.12.14 20건. GPU UUID import 전 반영, 로그 분할·실패, 시작권·하위 프로세스 스트림, 원자 종료 기록 확인 |
| GPU-07 | Linux·Windows 실행 그룹 | 01, 06 | 완료 | Windows 실프로세스 및 Linux 모의 검증 통과. Linux 실장비 GPU-16 이관 |
| GPU-08 | 출력 저장과 결과 대조 | 03 | 완료 | 보호 파일 준비·재사용과 누락 DB 등록, CPU·GPU 출력 연결 |
| GPU-09 | 실행 풀 두 개와 정상 실행 | 05, 07, 08 | 완료 | 모의 GPU와 Windows 실제 Supervisor 실행·반납 확인 |
| GPU-10 | 학습·추론 입력 준비 | 03, 05 | 완료 | 입력 준비 및 업무 이력 선별 테스트 통과 |
| GPU-11 | 기동 시 1회 복구 | 09, 10 | 완료 | 사망 JVM 소유권 인수와 대기 GPU 재개 테스트 통과 |
| GPU-12 | 주기 감시와 종료 복구 | 11 | 구현·로컬 검증 | 실행 증거·기한·반납 대조 구현. Linux 실장비 검증 대기 |
| GPU-13 | 후속 노드와 상위 실행 정합성 | 12 | 완료 | ADR-113·V53 상위 실행, 분기 합류·동시 복구와 출력 연결 구현 |
| GPU-14 | 비동기 API·학습·추론·화면 연결 | 13 | 완료 | 202 접수·조회와 PREPARING 화면, 타입 검사·빌드 확인 |
| GPU-15 | 로컬 통합과 장애 재현 | 14 | 로컬 검증 완료 | Java 237건·Python 28건 전부 통과. 실제 이미지 분류 포함, 프런트엔드 타입 검사·빌드 통과 |
| GPU-16 | Linux 실장비 검증과 운영 문서 | 15 | WSL 검증 완료 | Debian 13 systemd 257·JDK 21·사용자 D-Bus에서 실제 RTX 3060 Ti CUDA 실행, JVM 강제 종료 후 그룹 생존·재기동 인수·임대 반납 확인 |

## 1단계 설정과 저장 구조

### GPU-01. 기존 설정에 GPU 경로 추가

- **A**. [기한 설정](backend/gpu-lease-design.md#상태별-만료-시각)과 [입력·출력 설정](../operations/deployment.md#업무-입력-준비와-실행-출력-한도)을 기존 `StageExecutionProperties`, `ArtifactStorageProperties`, `application.yaml`과 대조합니다. 시간·파일 크기·[두 풀의 한도](../operations/deployment.md#동일-서버의-프로세서-병렬-실행--2026-12-02)·[로그 설정](backend/python-plugin-stage-design.md#설정과-전달)을 바인딩합니다. 기존 timeout과 CPU 설정을 유지합니다.
- **B**. [그룹 선택](backend/gpu-lease-design.md#실행-그룹-선택과-복구)에 따라 AUTO·SYSTEMD·WINDOWS_JOB과 종료 유예·명령 제한을 처리합니다. prod 차이만 프로파일에서 재정의합니다. 설정 검증은 기존 방식으로 수행합니다.
- **완료 기준**. 기본값과 유효하지 않은 한도를 검증합니다. Linux와 Windows의 모드 불일치 시 GPU 요청을 승인하지 않고 GPU 없는 로컬 환경에서 기존 CPU 경로를 사용할 수 있습니다.

### GPU-02. JVM과 GPU 임대 데이터

- **A**. [테이블 설계](backend/gpu-lease-design.md#테이블-제안)와 [DB 규칙](../db-schema/schema-rules.md)에 따라 신규 Flyway DDL로 `java_instance`, `gpu_device`, `gpu_lease`와 필요한 FK·고유 제약·조회 인덱스를 추가합니다. 시도별 임대 0~1건, 장치별 미반납 조회, 감사 컬럼을 확인합니다.
- **B**. Java 도메인, DAO·MyBatis 매핑과 JVM 기동 등록을 연결합니다. JVM UUID, 호스트, OS PID와 시작 시각, Linux 부팅·PID 네임스페이스 식별값을 보존합니다. 프로세서 버전의 GPU 필요 여부가 실제 실행 계획에 전달되도록 매니페스트·등록·조회 경로를 확인합니다.
- **완료 기준**. 기존 이력이 있는 DB와 빈 테스트 DB에서 마이그레이션을 확인합니다. 재기동마다 JVM ID가 달라지고 이전 행이 보존됩니다. 같은 GPU UUID 동시 등록과 같은 시도의 중복 임대를 검증합니다.

### GPU-03. 기존 실행 및 업무 테이블 확장

- **A**. [실행 전환](backend/gpu-lease-design.md#상태-전이-규칙), [결과 확정](backend/gpu-lease-design.md#결과-확정과-gpu-반납), [풀 인계](backend/gpu-lease-design.md#프로세서-풀과-gpu-작업-풀)를 함께 보고 V35 이후 변경을 작성합니다. 대기 담당자·기한, 시도별 준비 완료 시각, 그룹·OS·PID, 종료 요청·실행 종료, FINALIZING과 작업 경로가 빠지지 않게 합니다. V26 출력 상대 경로 길이도 점검합니다.
- **B**. [업무 입력 준비](backend/pipeline-stage-dispatch.md#업무-입력-준비)의 PREPARING, 선점 정보, 학습 이미지와 추론 포트의 확정 ID를 V39·V40 이후 변경에 반영합니다. `mapper/stage/StageExecution.xml`, 학습·추론 매퍼와 Java 모델을 함께 갱신합니다.
- **완료 기준**. 기존 상태와 NULL 이력 조회, 신규 상태·시간대 왕복, 기존 추론 원본 참조 제약을 검증합니다. 기존 CPU 시도가 GPU 복구 조회에 잡히지 않습니다.

## 2단계 임대와 상태 전이

### GPU-04. 동시 예약 제어

- **A**. [초기 전량 예약 정책](backend/gpu-lease-design.md#b-gpu별-단일-임대-승인)을 구현합니다. 장치 탐색은 잠금 밖에서 수행하고 현재 JVM 행과 GPU UUID 행을 순서대로 잠급니다. JVM 한도와 장치의 미반납 여부를 각각 검사합니다. GPU별 동시 임대 1건 제한은 승인 로직에만 두고 GPU-02의 임대 테이블에는 고정하지 않습니다.
- **B**. 프로세서 선점, 시도·입력 연결 생성, 장치 총 MiB를 예약한 RESERVED를 한 트랜잭션으로 묶습니다. 여력이 부족하면 WAITING과 원래 기한을 유지합니다.
- **완료 기준**. 독립 DB 연결 두 개로 같은 GPU, 같은 프로세서의 다른 GPU, 같은 JVM의 마지막 슬롯을 각각 경합시켜 한 건만 승인되는지 확인합니다. 시도 INSERT 뒤 롤백 시 미완성 임대나 시도가 남지 않아야 합니다.

### GPU-05. 기한·권한·입력 준비

- **A**. 기존 행을 잠근 뒤 얻은 DB 시각, 허용된 이전 상태, 소유자·버전·기한 조건으로 전이합니다. 변경 0건은 롤백 후 재조회합니다. 대기·예약·준비·실행 기한은 각 진입 시 한 번 저장합니다.
- **B**. [ADR-111](../decisions/ADR-111-processor-access.md)에 따라 임대 전에는 DB 권한과 입력 연결을 확인합니다. STARTING에서 실제 입력 복사·체크섬 검증과 요청 파일 준비를 수행합니다. 각 프로세서 실행 직전 최초 요청자의 현재 권한을 다시 검사하는 서비스를 준비합니다. 인증 정보는 요청 파일에 넣지 않습니다.
- **완료 기준**. 잠금 대기 중 만료, 기한과 정확히 같은 시각, 설정 변경 후 재기동, 조회 권한만 회수된 경우를 검증합니다. 실제 복사 접근 실패는 시도 실패와 임대 반납을 함께 확정하고 재제출하지 않습니다.

## 3단계 Python 실행과 OS 제어

### GPU-06. Runner와 Supervisor

- **A**. [공통 Runner](../../backend/src/main/resources/python/plugin_runner.py)의 계약 2와 원자적 결과 저장을 유지합니다. CUDA 초기화와 플러그인 import 전에 해당 프로세스에만 GPU UUID를 적용하고 [공통 로그 설정](backend/python-plugin-stage-design.md#플러그인-로그-처리)을 초기화합니다.
- **B**. Supervisor에서 시도별 시작 승인 파일을 획득하고 Runner를 시작합니다. stdout·stderr 동시 수집, 분할·합산 한도, 실패 사유와 로그 마감 후 [종료 기록](backend/gpu-lease-design.md#종료-기록과-기한-판정)을 원자적으로 게시합니다. Supervisor에는 실행 제한 타이머를 두지 않습니다.
- **완료 기준**. 기존 Python 테스트와 필요한 최소 추가 사례로 import 순서, print·logging·자식 출력, 분할 경계, 로그 쓰기 실패, 승인 파일 중복 획득 실패를 검증합니다. result.json만으로 성공 처리하지 않습니다.

### GPU-07. 운영 및 개발 환경별 실행 그룹

- **A**. [Linux 운영](backend/gpu-lease-design.md#linux-운영)의 systemd 독립 서비스 생성·조회·종료와 cgroup 하위 프로세스 확인을 구현합니다. OS 명령 대기와 실행 기한을 구분하고 응답 유실 시 같은 시도를 다시 시작하지 않습니다.
- **B**. [Windows 로컬](backend/gpu-lease-design.md#windows-로컬-테스트)은 같은 세션의 이름 있는 Job Object 생성과 멤버 PID 조회만 구현합니다. 기존 `PythonScriptRunner`의 JVM 종료 정리 동작이 독립 그룹까지 종료하지 않도록 경로를 분리합니다.
- **완료 기준**. 생성·조회·명령 시간 초과·그룹 부재·조회 불가가 구분됩니다. 로컬에서 미실행한 운영체제별 검증은 GPU-15 또는 GPU-16에 명시적으로 이관합니다.

## 4단계 실행과 결과 저장

### GPU-08. 아티팩트 저장과 중복 방지

- **A**. [출력 위치](backend/gpu-lease-design.md#출력-아티팩트-저장-위치)에 맞춰 `ArtifactService`, `LocalFileStorage`와 매퍼를 변경합니다. 미보호 출력은 원본 경로를 등록하고 보호 출력만 검증 후 별도 게시합니다. 기존 파일의 저장 위치와 실행용 입력 복사는 유지합니다.
- **B**. [결과 대조](backend/gpu-lease-design.md#결과-및-후속-작업-대조)에 따라 포트·내부 경로별로 실제 파일과 DB를 비교합니다. 파일 I/O를 잠금 밖에서 끝낸 뒤 모든 출력과 성공 상태를 한 번에 커밋합니다. 파일 목록을 나눠 INSERT해도 중간 커밋은 하지 않습니다.
- **완료 기준**. 동일 시도 복구를 두 번 수행해도 출력 연결과 파일이 중복되지 않습니다. 보호 복사 직후 장애, SQL 배치 중 롤백, 원본 손상, 크기 한도 초과, 일시적 저장소 오류를 구분합니다. 기존 미보호 원본은 롤백으로 삭제되지 않습니다.

### GPU-09. 두 실행 풀을 잇는 정상 경로

- **A**. [프로세서 풀과 GPU 작업 풀](backend/gpu-lease-design.md#프로세서-풀과-gpu-작업-풀)에 맞춰 `StageExecutionCoordinator`, `StageExecutionService`, `PythonScriptRunner`를 연결합니다. 준비 완료 시각을 커밋한 뒤 GPU 풀에 시도 ID를 제출하고 프로세서 슬롯을 반환합니다. GPU 워커가 재검사 후 그룹 ID·실행 기한·RUNNING을 함께 커밋하고 실제 실행합니다.
- **B**. 정상 종료 시 [반납 판정](backend/gpu-lease-design.md#gpu-반납-판정) 후 임대 RELEASED와 시도·프로세서 FINALIZING을 함께 커밋합니다. GPU 슬롯을 반환하고 프로세서 풀에 GPU-08 결과 처리를 제출합니다. 실패와 타임아웃은 별도 종료 절차를 사용합니다.
- **완료 기준**. 준비 완료 전 실행 0회, 중복 제출 시 실제 실행 1회, GPU 반납 후 결과 등록을 확인합니다. 결과 처리가 지연돼도 준비된 다른 작업은 GPU 풀을 사용할 수 있어야 합니다. 실행 중인 호출자가 같은 풀의 후속 작업을 동기 대기하지 않습니다.

### GPU-10. 학습·추론 입력과 실행 이력 연결

- **A**. `ModelTrainingService`와 `ModelInferenceService`에서 QUEUED 요청의 입력 준비를 선점합니다. PREPARING에서 고정 버전과 접수 당시 라벨 스냅샷을 사용하고 포트별 AVAILABLE 확정과 업무 입력 ID 기록을 함께 커밋합니다. 이전 선점자의 지연 갱신을 차단합니다.
- **B**. [외부 입력 계약](backend/python-plugin-stage-design.md#스테이지-외부-입력-계약)에 맞춰 완성된 ID만 받는 실행 경로를 구성합니다. 상위 요청·스테이지·입력·프로세서의 연결과 업무 RUNNING을 실제 실행 전에 커밋합니다. 내부 프로세서 출력 ID는 동적으로 연결합니다.
- **완료 기준**. 포트 일부 확정 후 중단해도 같은 ID를 재사용합니다. PREPARING 중 GPU 임대는 0건이며 미완성·타 공간 입력은 차단합니다. 학습과 추론이 동일한 스테이지 입력 계약을 사용합니다.

## 5단계 복구와 서비스 연결

### GPU-11. Java 기동 시 1회 복구

- **A**. 새 JVM 등록 후 일반 선점 전에 [미시작 임대](backend/gpu-lease-design.md#미시작-임대-기동-복구)를 조사합니다. 이전 JVM 종료가 확인된 RESERVED·STARTING은 기존 시도와 임대를 종료하고 동일 프로세서를 기한 내 WAITING으로 재등록합니다. PREPARING과 재등록 직후 연속 장애도 처리합니다.
- **B**. [RUNNING 기동 조사](backend/gpu-lease-design.md#running-기동-조사)에서 저장된 OS·그룹 유형과 ID로 기존 실행을 찾습니다. 살아 있으면 감시만 재개합니다. PID가 없어도 그룹을 조사하고 지연 시작을 차단한 뒤 종료 기록을 대조합니다.
- **완료 기준**. 정상 JVM의 예약, PID 재사용, 조회 불가, 두 JVM 동시 복구, RUNNING 커밋 직후와 PID 저장 전 장애를 구분합니다. RUNNING을 WAITING으로 되돌리지 않습니다. 주기 작업에서 전체 JVM 생존 검사를 반복하지 않습니다.

### GPU-12. 주기 감시와 종료 복구

- **A**. DB에서 만료 대상과 제출 누락을 조회합니다. 준비 완료 STARTING은 소유 JVM만 재제출합니다. 실행기와 스케줄러가 같은 절대 기한을 사용하고 종료 요청을 먼저 커밋합니다. OS 호출과 결과 파일 처리는 DB 잠금 밖에서 수행합니다.
- **B**. 미반납 임대와 별도로 [반납 후 미확정 시도](backend/gpu-lease-design.md#반납-후-복구)를 조회합니다. RUNNING + RELEASED는 종료 기록만 확인하고 FINALIZING은 GPU 없이 프로세서 풀에서 이어갑니다. GPU가 교체돼도 기존 작업 루트로 확인합니다.
- **완료 기준**. 두 경로가 동시에 반납해도 한 건만 갱신됩니다. 기한 내 완료의 지연 확인, 실행 시간 초과, 종료 기록 최종 누락, 접근 장애를 구분합니다. 이전 결과를 복구할 때 새 임대와 프로세스에 영향을 주지 않습니다.

### GPU-13. 후속 노드와 실패 정리

- **A**. [접수와 실패 전파](backend/pipeline-stage-dispatch.md#접수와-실패-전파)를 적용합니다. 메모리의 완료 알림이 사라져도 DB의 성공 시도·출력과 고정 정의에서 후속 프로세서를 찾습니다. 상위 실패 후 미시작 작업은 정리하고 이미 실행 중인 분기는 기존 정책대로 처리합니다.
- **B**. 스테이지 출력과 학습·추론 이력을 누락분만 보완합니다. [상위 파이프라인](backend/pipeline-stage-dispatch.md#결정-및-결과)은 구현 시점의 채택 범위를 확인합니다. 상세 스키마가 미확정이면 단독 스테이지 복구와 구분해 해당 부분만 보류 기록을 남깁니다. 채택 시 동일 파이프라인 실행·배치 키로 후속 스테이지를 한 번만 생성합니다.
- **완료 기준**. A → B·C → D에서 B만 성공한 경우 D는 0건, B와 C 모두 성공하면 동시 복구에도 D는 1건입니다. 상위 실패 직후 중단했을 때 남은 미시작 작업만 정리됩니다. 내부 노드 검증과 상위 파이프라인 검증을 구분합니다.

### GPU-14. 비동기 접수와 화면 전환

- **A**. [독립 스테이지 POST](backend/python-plugin-stage-design.md#독립-스테이지-비동기-접수)를 접수 커밋 후 202와 runId·Location을 반환하는 방식으로 전환합니다. GET은 현재 상태와 확정 결과를 조회합니다. 학습·추론은 GPU-10과 복구 경로에 연결합니다. 공개 API와 기존 호출부·테스트는 같은 변경에서 전환합니다.
- **B**. `frontend/src/api/modelTraining.ts`, `modelInference.ts`, `stages.ts`와 실제 호출 페이지를 대조합니다. 두 목록에서 공유하는 `isActiveTraining`과 상태 표시, 결과 페이지를 확인합니다. PREPARING 동안 조회를 유지하며 시도 FINALIZING을 업무 성공으로 표시하지 않습니다.
- **완료 기준**. 실행·조회 권한 조합별 403 또는 202, 접수 직후 조회, 새로고침, 권한 회수, 최종 결과 노출 및 기존 학습·추론 흐름을 확인합니다. 기존 GET 조회 권한과 입력 스냅샷을 보존합니다.

## 6단계 통합 검증과 운영 확인

### GPU-15. 로컬 통합

- **A**. 아래 장애 검증표에서 로컬로 가능한 항목을 실행합니다. 실제 OS·GPU 사용 여부, DB 종류, JVM 수를 구분해 기록합니다. Windows는 같은 세션에서 Job Object 멤버 PID 조회를 검증합니다.
- **B**. 기존 CPU 플러그인, 학습·추론·평가, 권한, 기존 이력 조회와 화면 빌드를 회귀 검증합니다. 광범위한 변경분을 통합한 시점에 전체 백엔드 테스트 필요성을 판단합니다.
- **완료 기준**. 로컬 결과와 실패 재현 방법이 기록되고 미수행 운영 검증은 GPU-16에 남아 있습니다. 모의 장치로 실제 GPU 검증을 대체했다고 기록하지 않습니다.

### GPU-16. Linux 실장비와 인수

- **A**. [운영 환경 전제](../operations/deployment.md#linux-gpu-실행-그룹-도입-계획)를 확인한 격리된 Linux GPU 환경에서 실제 장치 UUID·CUDA 노출, Java 재기동 전후 동일 그룹 생존, 자식 종료, 그룹 및 GPU 사용 종료 후 재할당을 검증합니다. 장애 재현은 전용 테스트 실행에 한정합니다.
- **B**. [아키텍처](../architecture/architecture.md), [API](../api/api.md), [테이블 정의](../db-schema/tables/README.md), [배포 문서](../operations/deployment.md)와 설계·ADR 색인의 구현 상태를 대조합니다. 실제 검증 결과와 미검증 항목을 구분하고 보류 사유와 후속 작업을 정리합니다.
- **완료 기준**. 실장비 결과와 근거가 남고 이전 그룹 종료 전 GPU 재할당, Python 중복 실행, 중복 결과 게시가 모두 0건입니다. 장비가 없거나 미해결 실패가 있으면 해당 검증을 대기로 유지합니다.

## 장애 검증표

각 행의 결과에는 환경, 실행 ID, 관찰한 DB 상태나 로그 위치를 남깁니다. 명령 실행 자체와 기대 동작 확인을 구분합니다.

| ID | 중단·경합 지점 | 기대 결과 | 실제 결과 |
|---|---|---|---|
| T01 | 초기 전량 예약에서 두 JVM이 동일 UUID를 요청, 한 JVM이 마지막 슬롯 동시 요청 | 해당 한도에서 한 시도만 승인. 나머지 WAITING | 기존 H2 슬롯 경합 및 Debian WSL 두 JVM 동일 UUID 경합 통과 |
| T02 | PREPARING 중 일부 입력 확정 후 종료 | 기존 ID 재사용, 이전 선점자 갱신 차단 | 학습·추론 상태 구성 시험 통과. Debian WSL 추론 JVM 강제 종료 후 입력 재사용 확인 |
| T03 | RESERVED·STARTING에서 소유 JVM 종료 | 기동 1회 복구, 이전 임대 반납, 동일 프로세서 기한 내 재대기 | 사망 JVM 인수 및 미시작 임대 복구 모의 테스트 통과 |
| T04 | 준비 완료 직후 풀 제출 누락, 프로세서 사이 권한 회수 | 중복 제출 시 한 번만 시작. 권한 회수 시 시작 0회 및 반납 | 중복 인수·권한 회수·시작 승인 경합 테스트 통과 |
| T05 | RUNNING 커밋 후 OS 호출 전·후, PID 기록 전 종료 | 지연 시작 차단 후 증거로 판정. 생존 그룹 유지, 재실행 0회 | Windows Job 시험 및 Debian WSL 실행 전후 강제 종료 통과 |
| T06 | 실제 입력 복사 접근 실패, 로그 쓰기 실패, 종료 기록 누락·조회 불가 | 복사 실패 즉시 종결·반납. 로그 실패와 최종 누락은 실패, 조회 불가는 재확인 | 입력·Python 로그·종료 증거 선별 테스트 통과 |
| T07 | 기한 직전 정상 완료와 종료 요청 경합, 자식 잔존 | 기한 내 완료 증거 우선. 종료 불명 시 예약 보존 | 경계·조회 불가 시험 및 Debian WSL 지연 확인·SIGTERM 무시 자식 종료 통과 |
| T08 | 반납 커밋 직후 재기동, 같은 GPU 새 임대 | 이전 FINALIZING만 복구. 새 임대 불변 | Debian WSL 실제 CUDA 실행 및 JVM 강제 종료 후 새 예약과 기존 결과 복구 통과 |
| T09 | 보호 파일 일부 게시, DB 등록 롤백, 결과 커밋 응답 유실 | 정상 파일 재사용, 출력 단일 커밋, 미보호 복사 0건 | Debian WSL 보호 파일 게시 중·커밋 전후 종료 통과. 응답 유실은 커밋 직후 JVM 종료로 모사 |
| T10 | 병렬 분기 동시 완료 또는 상위 실패 직후 종료 | 필수 출력 확정 후 한 번만 진행. 실패 시 미시작 정리 | Debian WSL 합류 전 JVM 종료 및 분기 실패 상태에서 JVM 종료 후 복구 통과 |

## 실행과 검증 기록 방법

- 매 작업의 실제 변경 범위에 맞춰 [저장소 지침](../../AGENTS.md)과 [루트 검증 방법](../../README.md)을 적용합니다. 아래 명령은 예시이며 아직 실행하지 않았습니다.
- Windows 백엔드는 새 PowerShell에서 아래 준비를 수행하고 Java와 Maven 양쪽이 JDK 21인지 확인합니다. 그 후 해당 단계와 관련된 테스트만 선택합니다.

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
java -version
mvn -version
Set-Location backend
mvn "-Dtest=StageExecutionTest,StageExecutionCoordinatorTest" test
```

| 대상 | 기존 검증 진입점 |
|---|---|
| 저장소·실행·매니페스트 | `ArtifactTest`, `StageExecutionTest`, `StageExecutionCoordinatorTest`, `ProcessorManifestTest` |
| 학습·추론·파이프라인 | `ModelTrainingTest`, `ModelInferenceTest`, `ClassificationWorkflowTest`, `PipelineTest`. 기존 정의 테스트만으로 실행 복구를 통과 처리하지 않음 |
| Python | `backend/`에서 `python -m unittest discover -s src/test/python -p "test_plugin_runner.py"`. Supervisor 검증은 해당 구현 때 추가한 실제 테스트명을 기록 |
| 프런트엔드 | `frontend/`에서 `npm run typecheck`, 통합 시 `npm run build`. 학습·추론 목록과 상세에서 실제 상태 변경도 확인 |

백엔드 서버 소스를 수정한 구현 작업을 마칠 때는 저장소 지침대로 기존 8080 바인딩을 정리하고 [로컬 백엔드 스크립트](../../bin/start-local-backend.ps1)를 숨김 창으로 재실행합니다. [설정 파일](../../bin/local.settings.ps1)의 포트에서 `GET /api/health` 응답을 확인하고 결과를 기록합니다. 문서만 바꾼 경우에는 재시작하지 않습니다.

## 작업 이력

### 2026-12-25 테스트 경로 수정 후 전체 회귀

`ClassificationWorkflowTest`의 `app.storage.artifacts.roots[work]`를 테스트 실행 경로인 `ROOT.resolve("runs")`로 맞췄습니다. 운영 코드는 변경하지 않았습니다.

- Windows Java 21에서 `mvn test` 237건이 모두 통과했습니다. 학습 300장과 평가 100장을 사용한 이미지 분류 학습·추론·평가도 실행했습니다.
- Windows Job의 PID를 확인할 수 있도록 Python 3.12 인터프리터를 직접 실행하고 가상환경의 패키지를 사용했습니다. `src/test/python` 전체 28건이 통과했습니다.
- 두 테스트 묶음 합계 265건에서 실패·오류·건너뜀은 모두 0건입니다. 프런트엔드는 `npm run build`로 TypeScript 타입 검사와 Vite 빌드를 통과했습니다.

### 2026-12-25 테스트 경로 수정 전 전체 회귀

Windows Java 21에서 실제 학습 300장·평가 100장으로 Maven 237건 중 236건 통과, ClassificationWorkflowTest 1건 실패, 건너뜀 0건. 격리 복사본에서 테스트의 app.storage.artifacts.roots[work]를 실행 작업 디렉터리와 일치시키자 해당 시험이 통과했습니다. 원본 테스트는 변경하지 않았습니다. Python 3.12 직접 실행으로 28건 통과했습니다. Windows 가상환경 실행기를 사용하면 Job PID 관련 2건이 실패했습니다. 프런트엔드 npm run build는 타입 검사와 빌드 모두 통과했습니다.

### 2026-12-25 Debian WSL 추가 장애 시험

격리 복사본 `/home/gpu-test/verify.I8LM/check`에서 H2 파일 DB(WRITE_DELAY=0), Java 21, systemd 사용자 서비스로 시험했습니다. 시험 전용 종료 지점에서 Runtime.halt를 호출하고 새 JVM에서 복구 메서드를 직접 실행했습니다.

- T02. 추론 source 확정 후 weights 확정 전 종료(72). 기존 source ID 유지, dataset 아티팩트 1건, 추론 성공. 학습 경로는 기존 상태 구성 시험까지 확인했습니다.
- T05. RUNNING 커밋 후 OS 시작 직전(75)과 직후(76) 모두 PID 미기록을 확인했습니다. 전자는 launch.closed와 EXIT_MISSING, 후자는 Python 호출 1회와 성공을 확인했습니다. 모두 임대를 반납했습니다.
- T07. 기한 5초 내 종료 후 감시를 6.5초 지연해 성공과 반납을 확인했습니다. 별도 작업에서는 SIGTERM 무시 자식을 생성하고 유예 1초 후 자식 PID 소멸, TIMED_OUT과 반납을 확인했습니다. 동일 순간의 종료 요청 경합은 강제하지 않았습니다.
- T09. 보호 파일 2개 중 첫 게시 후(91), DB 등록 후 커밋 전(92), JDBC 커밋 후 트랜잭션 관리자 반환 전(93)에 연속 종료했습니다. 복구 시 출력 연결은 순서대로 0·0·1건이었으며 보호 파일 inode 유지, 최종 파일 2개와 시도·출력 각 1건을 확인했습니다. 네트워크 단절은 주입하지 않았습니다.

### 2026-12-25 Debian WSL 장애 시험

격리 복사본 `/home/gpu-test/verify.I8LM`에서 Java 21, H2 파일 DB와 WRITE_DELAY=0을 사용했습니다. 강제 종료는 시험 복사본에만 Runtime.halt를 넣었습니다. 종료 단계의 Maven 실패는 의도한 종료 코드로 확인했고 새 JVM의 검증은 모두 통과했습니다.

- T01. AUTO_SERVER 공유 DB에서 JVM PID 331과 516이 RTX 3060 Ti 8192 MiB 한 장을 동시에 요청했습니다. 미반납 임대 1건, WAITING 1건이었습니다.
- T08. 실제 CUDA 초기화와 Python 종료 후 결과 확정 진입 시 종료했습니다(82). 새 JVM에서 RELEASED와 FINALIZING을 확인하고 같은 UUID에 새 예약을 만든 뒤 기존 실행을 두 번 복구 요청했습니다. 기존 시도와 출력 각 1건, 성공 상태와 신규 예약 전체 필드 불변을 확인했습니다. 신규 예약의 Python 실행은 생략했습니다.
- T10. CPU Python 분기 A·B·C 성공 후 D 생성 전에 종료했습니다(83). 새 JVM에서 복구를 동시에 두 번 호출해 D 1건, 전체 시도 8건, 최종 출력 1건과 성공을 확인했습니다. 별도 시험에서는 B 실패와 C 대기 행을 구성하고 상위 실패 처리 전에 종료했습니다(84). 재기동 후 두 번 대조해 상위 FAILED, 대기 프로세서 SKIPPED, D 0건을 확인했습니다. 두 시험 모두 주기 호출 대신 복구 메서드를 직접 호출했습니다.

| 2026-12-24 · T02 보완 | 추론 입력 확정 시 요청 행 잠금으로 재선점과 직렬화. 학습·추론 부분 준비 복구 테스트 추가 | Java 21 Maven 선별 2건 통과. 사망 JVM 행을 구성해 기존 아티팩트 재사용과 이전 선점 갱신 거부 확인 | 실제 JVM 강제 종료 시점 재현은 미검증 |

| 2026-12-24 · GPU-13 실패 정리 보완 | 상위 실패 확정 시 스테이지 행 잠금 아래 다른 분기의 WAITING 프로세서를 즉시 SKIPPED 처리 | Java 21 선별 테스트 3건 통과. 분기 합류·선행 실패·대기 정리 확인 | 운영 호스트 배포 검증은 별도 |

| 2026-12-24 · GPU-13 상위 실행 | ADR-113, V53, 파이프라인 실행 API·복구 대조, 스테이지 시작 차단 및 프런트 API 타입 추가 | Java 21 StageExecutionTest·PipelineTest·GpuExecutionMigrationTest 선별 통과. 실제 Python 분기와 동시 복구, 프런트 타입 검사 및 로컬 /api/health UP 확인 | 운영 DB V53 적용 및 운영 호스트 확인 필요 |

최신 항목을 위에 추가합니다. 진행표와 첫 표를 함께 갱신합니다. 커밋 전이라면 변경 파일 경로를 적고 비밀값과 접속 정보는 남기지 않습니다.

| 일자·작업 ID | 완료한 범위와 변경 파일 또는 커밋 | 실제 검증 명령과 결과 | 중단 지점·다음 행동 |
|---|---|---|---|
| 2026-12-24 · GPU-16 장애 시험 주의 | 첫 H2 파일 DB 강제 종료 시험에서 최근 실행 행이 남지 않아 `WRITE_DELAY=0`과 새 격리 DB로 재시험 | 재시험에서 JVM 소유권 인수·기존 그룹 생존·임대 반납 통과 | 운영 DB의 커밋 내구성 설정은 배포 환경에서 확인 |
| 2026-12-24 · GPU-16 | 별도 Debian 13 WSL 설치. systemd 257, 사용자 D-Bus, JDK 21, Maven 및 비특권 `gpu-test` 사용자 서비스 준비. 기존 Ubuntu 유지 | 격리 소스 복사본에서 실제 GPU 탐색·CUDA 필수 확인을 포함한 Java 선별 19건 통과. 실제 테스트 JVM 강제 종료 후 systemd 그룹 생존, 새 JVM 소유권 인수·기존 시도 재사용·임대 2건 반납 확인 | H2 파일 DB는 장애 시험에 `WRITE_DELAY=0` 사용. 운영 호스트별 접근 조건은 배포 시 확인 |
| 2026-12-24 · GPU-16A 부분 | WSL Ubuntu 22.04에서 실제 RTX 3060 Ti UUID, CUDA `cuInit`·장치 수 1개, Supervisor `exit.json`·`result.json`, cgroup 자식 종료 확인 | Linux Python 플러그인 테스트 20건 통과. 임시 사용자 단위를 `systemctl --user link --runtime`으로 실행·정지·정리 | systemd 249의 `systemd-run --expand-environment=no` 미지원, `/run/user/1000/bus` 부재, Java 미설치. 실제 Java 실행기 경로와 JVM 장애 복구는 미검증. systemd 254 이상·사용자 D-Bus·JDK 21 및 DB가 있는 Linux에서 재검증 |
| 2026-12-24 · 회귀 수정 | 실패한 테스트 5개 클래스의 현재 계약·스키마 기대값 수정 | 선별 12건 통과. 전체 `mvn test` 231건 실패 0건·건너뜀 1건 | 실제 데이터가 없는 `ClassificationWorkflowTest` 건너뜀 |
| 2026-12-24 · GPU-15 | `GpuExecutionEvidenceTest`에 종료 증거·기한 경계·식별자·로그 완료 검증 추가. 장애표에 실제 검증 범위 기록 | 전체 `mvn test` 231건 실패 0건·건너뜀 1건. GPU 선별 52건 통과. 첫 선별 실행은 Python 경로 누락으로 실패했고 기존 Python 경로 지정 후 통과 | Windows `nvidia-smi`에서 RTX 3060 Ti 8192 MiB 조회 확인. WSL 조회는 접근 거부. Linux systemd·CUDA 실장비 GPU-16 대기 |
| 2026-12-24 · GPU-12 보완 | 실행 그룹 조회 불가 상태에서도 기한이 지나면 종료 요청을 시도하고 증거 확인 전 임대는 유지 | `mvn '-Dtest=GpuExecutionEvidenceTest' test` 1건 통과. 최종 소스 백엔드 숨김 재시작 후 `/api/health` UP 확인 | Linux 실장비 인수와 장애표의 실환경 검증 대기 |
| 2026-12-24 · GPU-08~14 | 출력 준비·등록 분리, GPU 풀·완료 감시·JVM 소유권 복구, 학습·추론 입력 준비와 비동기 API 연결. V52 및 ADR-112 추가 | Java 21 Maven 핵심 103건 통과. Windows Supervisor 실제 자식 실행과 모의 GPU 임대 반납, 사망 JVM 인수 확인. Python `test_plugin*.py` 20건 통과. 프런트 타입 검사·빌드 통과 | 상위 파이프라인 실행 스키마는 채택 전 보류. GPU-15 장애표 추가 검증 및 GPU-16 실장비 인수 남음 |
| 2026-12-24 · GPU-15 | 전체 백엔드 회귀 및 로컬 서버 적용 | `mvn test` 230건 중 실패 6건, 건너뜀 1건. 실패는 UserIdentityTest의 기존 데이터셋 요청과 DatabaseMigrationTest·DatasetPermissionSeedTest·LocalAppSeedTest·WorkspaceMigrationTest의 기존 기대값 불일치. 핵심 선별 103건은 통과 | 로컬 H2 V51→52 적용 성공. `bin/start-local-backend.ps1` 숨김 재시작 후 `/api/health` UP 확인. 전체 회귀 실패 및 Linux 실장비 검증은 미해결 |
| 2026-12-24 · GPU-08B 진행 | `ArtifactService.reconcileOutput`에서 기존 파일 대조·누락 등록·보호 파일 복구, CPU 출력 연결 | Java 21 Maven ArtifactTest·StageExecutionTest 29건 통과 | 기존 포트 연결 재사용과 동시 확정 트랜잭션은 추가 구현 필요 |
| 2026-12-24 · GPU-08A | 원본 참조, 보호 파일의 시도·포트·내부 경로 해시 기반 게시 및 기존 파일 대조 | Java 21 StageExecutionTest·ArtifactTest 28건 통과 | GPU-08B. 게시에는 하드 링크 지원 파일시스템 필요 |
| 2026-12-24 · GPU-08A 진행 | 아티팩트 원본 참조·보호 복사와 CPU 출력 경로 연결, 작업 루트 설정 | Java 21 StageExecutionTest·ArtifactTest 27건 통과. Windows Python 3.12 경로 지정 | 보호 파일의 결정적 경로와 원자 게시, 전용 한도 경계 테스트 필요 |
| 2026-12-24 · GPU-08A 진행 | `ArtifactStorage.writeOutput`과 `LocalFileStorage` 출력 전용 한도 추가 | Java 21 `mvn '-Dtest=ArtifactTest' test` 5건 통과 | 저장 경로 참조와 보호 복사는 미연결. 다음에 `ArtifactService`·`ArtifactStorage` 확인 |
| 2026-12-24 · GPU-07A/B | `GroupCommand`, `SystemdExecutionGroup`, `GpuProcessGroup`, `windows_job.py` | Java 21 `mvn "-Dtest=GpuProcessGroupTest,SystemdExecutionGroupTest,GpuDiscoveryTest,StageExecutionTest#preparesGpuRequestFromCommittedInputs" test` 19건 통과 | 단계별 모델 선택 계획 폐기. 다음 GPU-08A |
| 2026-12-24 · GPU-06B | `plugin_supervisor.py`, `plugin_logs.py`, `GpuInputPreparation`에 공통 파일과 시작권 준비 | Python 3.12.14 `python -m unittest discover -s src/test/python -p "test_plugin*.py"` 총 20건 통과 | Java 쪽 공통 파일 복사 검증 예정 |
| 2026-12-24 · GPU-06A | `plugin_runner.py`, `test_plugin_runner.py`에 CUDA UUID와 레벨별 로깅 | 실제 자식 프로세스 테스트 8건 통과. CUDA 라이브러리·실제 GPU 미사용 | Supervisor와 연계 |
| 2026-12-24 · GPU-07B 착수 | `windows_job.py`와 Supervisor 연계, Linux 명령 계약 확인 | OS 그룹 검증 전 | Windows 동일 세션 멤버 확인, Linux 실장비 GPU-16 |
| 2026-12-24 · GPU-05B | `ProcessorRequest`, `GpuInputPreparation`, `GpuExecutionService`, `StageExecutionTest` 실제 입력·오류 분류. `GpuLeaseServiceTest` NOWAIT 건너뛰기 추가 | Java 21 `mvn "-Dtest=GpuExecutionMigrationTest,GpuLeaseServiceTest,GpuDiscoveryTest,StageExecutionPropertiesTest,StageExecutionCoordinatorTest,StageExecutionTest,ProcessorManifestTest,ModelTrainingTest,ModelInferenceTest,ArtifactTest" test` 90건 통과. 테스트 세션에 기존 `target/test-python-*`와 Python 3.12.14 경로 사용. `git diff --check` 통과 | `bin/start-local-backend.ps1` 숨김 기동, 로컬 H2 V47→51 마이그레이션 4건 성공, `/api/health` UP 재확인. GPU-06A/B |
| 2026-12-24 · GPU-05A | `GpuExecutionService`와 `GpuLease.xml` 상태 전이·기한 비교·반납 구현 | `mvn "-Dtest=GpuLeaseServiceTest,StageExecutionPropertiesTest,StageExecutionCoordinatorTest,StageExecutionTest" test` 55건 통과. 준비 작업은 모의 객체로 주입 | GPU-05B 실제 입력 복사 검증 |
| 2026-12-24 · GPU-05B 권한 | `ProcessorAccessService`, `StageExecutionService`에서 접수·시도·결과 권한 재확인 | `StageExecutionTest,ProcessorManifestTest,ModelTrainingTest,ModelInferenceTest,GpuLeaseServiceTest` 39건 통과 | 공통 입력 코드 반영 후 재확인 |
| 2026-12-24 · GPU-04B | `GpuLeaseService`, `GpuLease.xml`, `V51__add_gpu_clock.sql` | `GpuLeaseServiceTest` 5건 통과. 서로 다른 H2 세션으로 GPU·프로세서·JVM 슬롯 경합, 입력·시도·임대 동시 롤백, 기한 검증 | 최초 WAITING 기한 추가 경로 재검증 |
| 2026-12-24 · GPU-04A | `GpuDiscovery`, `GpuDeviceRegistry`, `GpuLeaseDao` | `mvn "-Dtest=GpuLeaseServiceTest,GpuDiscoveryTest" test` 15건 중 장치 조회 모의 테스트 10건 통과 | 실제 장비는 GPU-16 |
| 2026-12-24 · GPU-04A·05A 착수 | H2 Shell 트랜잭션 내 2회 시각 비교 | `CURRENT_TIMESTAMP`가 고정됨을 재현. `java.time.Instant.now` H2 별칭 두 호출의 시각 차이 확인 | V51 작성과 경합 검증 |
| 2026-12-24 · GPU-02A/B | `GpuExecutionMigrationTest`, `GpuDeviceRegistry`, `StageExecutionTest` | Java 21 `StageExecutionTest#registeringSameGpuConcurrentlyPreservesTheFirstRow` 통과. 기존 V35 H2 제약이 생성 세션 종료 후 실패해 테스트 연결을 유지하도록 수정, `mvn -Dtest=GpuExecutionMigrationTest test` V47→50 및 재적용 통과 | GPU-04A/B. 로컬 DB 미적용 |
| 2026-12-24 · GPU-03B | `ModelTraining`·`ModelInference` 모델·서비스·XML과 테스트 변경 | Java 21 `mvn "-Dtest=StageExecutionTest,ProcessorManifestTest,ModelTrainingTest,ModelInferenceTest,ArtifactTest" test` 33건 통과 | 기존 DB 업그레이드 검증 |
| 2026-12-24 · GPU-02B | `JavaInstanceRegistry`, `GpuLeaseDao`, `GpuLease.xml`, `ProcessorManifestReader`, 실행 계획과 테스트 | 위 선별 검증에 JVM ID 갱신·기존 행 보존·중복 임대·GPU 버전의 CPU 직접 실행 거절 포함 | 동일 UUID 동시 등록 검증 추가 |
| 2026-12-24 · GPU-01B·03A | 설정·조정자와 GPU 이력 검증 | Java 21 `mvn "-Dtest=StageExecutionPropertiesTest,StageExecutionCoordinatorTest,StageExecutionTest#roundTripsGpuHistoryAndFindsOnlyReleasedPendingAttempts" test` 25건 통과. 빈 H2 Flyway V50 성공 | GPU-02B·03B 검증 |
| 2026-12-24 · GPU-03A·03B | V49·50 DDL, `StageExecutionRows`·`StageExecution.xml` 및 이력 테스트 작성 | H2 Shell 2.4.240 빈 DB V1~50 실행, 새 상태 제약 4건 확인 | 학습·추론 XML과 테스트 마무리 |
| 2026-12-24 · GPU-02A | `V48__create_gpu_leases.sql` 및 JVM 등록·GPU DAO 작성 | 빈 H2 DDL 확인. 기존 DB 미적용 | 중복·기동·매핑 검증 |
| 2026-12-24 · GPU-01B | 실행 그룹·prod 설정, `StageExecutionPropertiesTest` 작성 | Maven 미실행 | Java 21로 선별 검증 |
| 2026-12-24 · GPU-01A | `application.yaml`, `StageExecutionProperties`, `ArtifactStorageProperties` 기한·풀·로그·출력 한도 바인딩 작성 | 실행 검증 전. 기존 생성자 사용처 확인 | GPU-01B와 함께 컴파일·설정 검증 |
| 2026-12-24 · 1단계 착수 | GPU-01~03 대상과 검증 순서 확인 | `git status --short --branch`, `git log -1 --oneline`, `git diff --stat`, `git diff --cached --stat` 확인. 기존 변경 보존 | 설정·DDL·매핑 구현 후 단위별 검증 |
| 2026-12-24 · 계획 | 설계·소스 기준선 확인, 작업계획과 색인 작성 | PowerShell로 문서 링크·작업 의존성 확인, `git diff --check` 통과. 기능 검증 미실행 | GPU-01A 설정 바인딩부터 시작 |

기록에 필요한 세부 항목이 많을 때는 아래 양식을 복사해 최신 행 아래에 붙입니다.

```text
작업 ID / A·B / 진행 상태 / 브랜치·HEAD
변경한 파일과 마지막으로 끝낸 함수 또는 SQL
DB 마이그레이션 파일명 / 실제 적용 환경·버전 / 미적용 여부
실제 검증 명령 / 결과 / 실패 메시지 요약 / 서버 상태
미해결 항목과 필요한 환경
다음에 열 파일 / 수행할 첫 변경 또는 재현 명령
```
