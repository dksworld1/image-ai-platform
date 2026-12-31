# 설계 문서 안내

이 디렉터리는 제품 설계와 기능 구현 단계에서 축적하는 개념, 원리, 결정 및 완료 조건을 보관합니다. 문서는 실제 구현 상태와 구분해 작성하고, 미확정 사항은 결정된 사실처럼 기록하지 않습니다.

## 문서 분류

- [파이프라인 실행과 후속 스테이지 중복 방지](decisions/ADR-113-pipeline-execution.md)
- [Docker 이미지 루트와 플러그인 상대 경로 분리](decisions/ADR-114-docker-image-root.md)
- [Docker 실행 그룹과 임대 행 잠금](decisions/ADR-115-docker-execution-group.md) · 시작 직전 재잠금은 ADR-119로 대체
- [Docker와 네이티브의 파일 기반 시작권 통일](decisions/ADR-119-docker-launch-claim.md)
- [GPU 실행 감시와 스테이지 재개](decisions/ADR-120-gpu-monitor-recovery.md)
- [네이티브와 Docker 실행기 분리](decisions/ADR-121-plugin-execution-runtime.md)
- [파이프라인 실행 모드 고정과 컨테이너 정리](decisions/ADR-122-execution-mode-cleanup.md)
- [Docker 컨테이너 생성 후 실행 승인](decisions/ADR-123-docker-create-before-running.md)
- [Docker 컨테이너 장기 미발견 판정](decisions/ADR-124-container-absence.md)
- [실행 승인 판정과 종료·정리 복구](decisions/ADR-125-runtime-recovery.md)
- [RUNNING 종료 요청 통합](decisions/ADR-126-running-termination.md)
- [라벨 일괄 저장과 MyBatis 실행기 분리](decisions/ADR-127-mybatis-label-batch.md)
- [업무 트랜잭션과 후속 처리의 선언적 관리](decisions/ADR-131-declarative-transactions.md)
- [파이프라인의 독립 작성본 복제](decisions/ADR-132-pipeline-drafts.md)
- [공개 파이프라인 학습과 포트별 입력 준비](decisions/ADR-133-training-port-inputs.md)
- [파이프라인 진행 및 학습 완료 이벤트](decisions/ADR-134-pipeline-events.md)
- [JVM별 단일 소비자와 GPU 가용 이벤트](decisions/ADR-135-gpu-allocation-queue.md)
- [공개 파이프라인 기반 모델 추론](decisions/ADR-136-inference-pipeline.md)
- [아티팩트 출처 보존과 양방향 조회](decisions/ADR-137-artifact-provenance.md)
- [파이프라인 진행 오류의 실패 확정과 복구 범위](decisions/ADR-138-pipeline-failure.md)
- [폐기된 아티팩트셋 테이블 정리](decisions/ADR-130-retire-artifact-sets.md)
- [모델 학습의 파이프라인 자동 구성과 실행](decisions/ADR-129-training-pipeline.md)
- [플러그인 루트와 상대경로](decisions/ADR-128-plugin-root.md)
- [프로세서 GPU 사용 조건과 매개변수 보존](decisions/ADR-139-processor-device-policy.md) · [이전 장치 정책](decisions/ADR-117-execution-device.md)
- [DB 기반 파이프라인 실행 컨텍스트](decisions/ADR-118-pipeline-context.md)
- [프로세서 실행환경 참조 재사용](decisions/ADR-116-runtime-ref.md)

- [GPU 스테이지 실행 소유권과 업무 연결](decisions/ADR-112-stage-execution-ownership.md)

- [GPU 임대 및 실행 복구 구현 계획과 인수인계](plans/gpu-execution-implementation-plan.md) · 다음 작업, 단계별 완료 기준, 검증 이력
- [GPU 상태 전이 시 행 잠금과 기한 검사](decisions/ADR-099-gpu-transition-locks.md)
- [프로세서별 권한 재검사와 입력 접근 실패 처리](decisions/ADR-111-processor-access.md)
- [입력 준비 복구와 비동기 실행 권한 및 파일 접근 기준](decisions/ADR-110-input-preparation-and-access.md)
- [스테이지 외부 입력을 완성된 아티팩트 ID로 통일](decisions/ADR-109-stage-artifact-inputs.md)
- [독립 스테이지 실행 비동기 접수](decisions/ADR-108-async-stage-api.md)
- [GPU 임대 전 실행 여력 확인과 반납 판정](decisions/ADR-107-gpu-admission-release.md)
- [프로세서 풀과 GPU 작업 풀 분리 및 반납 후 복구](decisions/ADR-106-processor-gpu-pools.md)
- [결과 확정 전 GPU 반납과 실행 복구 기준](decisions/ADR-105-gpu-finalizing.md)
- [실행 그룹 선택과 시도별 OS·실행 방식 보존](decisions/ADR-104-execution-group-settings.md)
- [Linux 독립 서비스와 Windows 로컬 실행 그룹](decisions/ADR-103-os-execution-groups.md)
- [GPU 한 장의 총 메모리를 한 시도에 예약](decisions/ADR-102-exclusive-gpu-lease.md)
- [출력 아티팩트의 보호 여부에 따른 저장 방식](decisions/ADR-101-output-artifact-storage.md)
- [실행 결과와 후속 작업의 누락분 복구](decisions/ADR-100-output-reconciliation.md)
- [GPU 작업 상태별 만료 시각 고정](decisions/ADR-098-gpu-state-deadlines.md)
- [Java 기동 시 준비 중이던 GPU 작업의 대기 복귀](decisions/ADR-097-starting-recovery.md)
- [GPU 실행 전 RUNNING 커밋과 기동 조사](decisions/ADR-096-running-before-launch.md)
- [Java 인스턴스별 PID 등록과 미시작 작업 재등록](decisions/ADR-095-java-instance-recovery.md)
- [GPU 보유 서버의 미시작 예약 복구](decisions/ADR-094-reserved-recovery.md)
- [실행 시도 ID 기반 권한 재검사](decisions/ADR-093-attempt-authorization.md)
- [요청 파일 기반 복구 이력](decisions/ADR-092-recovery-authorization.md) · ADR-093으로 대체
- [Java 실행기와 스케줄러의 단일 실행 기한](decisions/ADR-091-java-execution-timeout.md)
- [Supervisor 종료 기록 최종 미생성 시 실행 실패](decisions/ADR-090-missing-exit-record.md)
- [동일 호스트에서 Python 실행 복구](decisions/ADR-089-local-execution-recovery.md)
- [STARTING 임대의 실행 상태 복구](decisions/ADR-088-starting-reconciliation.md) · ADR-096으로 대체
- [Supervisor 시작과 GPU 임대 회수의 직렬화](decisions/ADR-087-lease-start-lock.md)
- [실행 기한 분리 이력](decisions/ADR-086-execution-deadlines.md) · ADR-091로 대체
- [로그 저장 실패와 실행 기한의 이중 감시](decisions/ADR-085-plugin-log-failure-timeout.md)
- [Supervisor의 표준 스트림 수집과 로그 파일 분할](decisions/ADR-084-supervisor-log-rotation.md)
- [Python 플러그인 로그 레벨과 파일 경로 관리](decisions/ADR-083-python-plugin-logging.md)
- [GPU 자동 등록과 임대 승인 및 Python 실행 시작 제어](decisions/ADR-082-gpu-admission-and-start.md)
- [JVM 종료 후 Python 실행 유지와 스케줄러 완료 처리](decisions/ADR-081-python-execution-lifetime.md)
- [GPU 임대 추적 키에 실행 호스트 포함](decisions/ADR-080-gpu-lease-host-trace.md)
- [GPU UUID별 DB 임대 잠금](decisions/ADR-079-gpu-lease-lock.md): GPU 장치 행 단위 동시 할당 제어

- [라벨 버전 논리 삭제](decisions/ADR-078-label-version-deletion.md)
- [라벨 버전별 라벨셋 자동 복원](decisions/ADR-077-remember-label-set.md)
- [라벨셋 기반 이미지 라벨 선택](decisions/ADR-076-label-set-selection.md)

- [라벨셋의 표시 설정과 속성 정의](decisions/ADR-075-label-settings.md)

- [이미지 라벨 엑셀 일괄 편집](decisions/ADR-074-label-workbook.md)

- [영구 버전과 파일별 추가 설명](decisions/ADR-073-version-additional-descriptions.md)

- [계정별 화면 테마 저장](decisions/ADR-072-user-preferences.md)

- [최초 데이터셋 편집본](decisions/ADR-071-initial-dataset-draft.md)

- [7일 고정 로그인 세션과 토큰 회전](decisions/ADR-070-fixed-refresh-session.md)

- [화면 스토리보드](storyboards/README.md): 기능별 화면 구성 이미지, 사용자 흐름과 설계 상태
- [이미지 관리 스토리보드](storyboards/image-management/README.md): 목록·일반/수정 업로드·원본 상세의 설계와 현재 구현 기록

- [실제 이미지 분류 학습·추론·평가](plans/backend/model-classification-workflow.md): 과제 1~4 구현·실제 이미지 검증, 모델 목록과 이미지별 결과 모달
- [모델 학습·추론 향후 과제](plans/backend/model-ml-follow-up.md): 실제 모델 연동·결과 활용·장시간 운영의 남은 과제 및 추천 검토 순서
- [모델 학습 화면과 실행](decisions/ADR-067-model-training-workflow.md): 연관 라벨 선택·공개 스테이지 실행·이력/새 학습 탭
- [제품 개요](product/project-overview.md): 제품 목적과 주요 기능
- [기능 정의서](product/functional-specification.md): 확정된 3단계 기능 분류, 기능 ID 및 미정 세부 정책
- [지원 포트폴리오 기록](portfolio/README.md): 채용공고 적합도 분석과 프로젝트 어필 근거
- [아키텍처](architecture/architecture.md): 현재 시스템 구성과 기술 경계
- [프로세스 내부 아티팩트 생명주기](decisions/ADR-051-in-process-artifact-lifecycle.md)
- [아티팩트 스토리지 인터페이스](decisions/ADR-050-artifact-storage-interface.md)
- [아티팩트 로컬 스토리지 분리](decisions/ADR-048-local-file-storage-module.md)
- [아티팩트와 파일 통합](decisions/ADR-049-artifact-file-unification.md)
- [아티팩트셋 폐기 이력](archive/artifact-set/README.md)
- [API 계약](api/api.md): 현재 제공하는 HTTP API와 변경 원칙
- [DB 테이블 정의서](db-schema/tables/README.md): 기능별 DB 테이블 구조 및 제약
- [공통 스키마 생성 규칙](db-schema/schema-rules.md): 생성·수정 공통 컬럼과 시스템 작업자 ID `'0'`
- [DB 마이그레이션 설정](operations/database-migration.md): DB별 Flyway 활성화, SQL·seed 경로와 생략 처리
- [예정 개발 아이템](plans/development-backlog.md) — 분야 구분 없이 관리하는 공통 개발 목록
- [개발 계획·설계·진척 관리](plans/README.md): 로드맵·작업계획·설계 제안·단계별 구현 기록의 통합 목록
- [개발 로드맵](plans/README.md#개발-로드맵): 현재 상태와 다음 설계 항목
- [과거 버전으로 편집 시작](decisions/ADR-053-edit-from-dataset-version.md): 확정 스냅샷·바이트를 보전하며 공유 편집본을 준비하고 다음 번호로 새 버전 생성
- [데이터셋 버전 편집본 저장](decisions/ADR-054-persist-dataset-version-draft.md): 편집 중 목록 항목, 중간 저장 및 영구 확정
- [독립 데이터셋 버전 편집본과 상세 주소](decisions/ADR-055-independent-dataset-version-drafts.md): 편집본별 독립 구성과 브라우저 탐색
- [편집본과 영구 버전 삭제](decisions/ADR-056-dataset-version-deletion.md): 개별 삭제와 기준 버전 삭제 후 편집본 유지
- [데이터셋 버전 스냅샷 결정](decisions/ADR-052-dataset-version-snapshots.md): 전체 구성 스냅샷·파일 재사용·참조 삭제 보호, 버전 관리 화면·백엔드 구현
- [데이터셋 버전 테이블](db-schema/tables/dataset/dataset-version.md): V27의 버전·이미지/파일 스냅샷과 참조 보호
- [데이터셋 라벨 스냅샷](decisions/ADR-063-dataset-label-snapshots.md): 영구 버전별 다중 라벨과 추가 속성 보존
- [데이터셋 라벨셋](decisions/ADR-064-dataset-label-sets.md): 같은 데이터셋의 영구 버전 간 라벨 정의 목록 재사용
- [개발자 도구와 샘플 입력](decisions/ADR-065-developer-sample-shortcuts.md): 로컬 개발자 역할과 업무 화면 바로가기
- [현재 라벨 버전 덮어쓰기](decisions/ADR-066-overwrite-label-version.md): 같은 버전 번호로 라벨 정의·매핑·속성 정정
- [데이터셋 업무 개발 작업계획서](plans/dataset-development-plan.md): 사용자 지시용 작업 ID·상태·선행 조건·완료 기준
- [실행 파이프라인 설계 데이터 모델링](plans/execution-pipeline-data-modeling.md): 아티팩트·파일 백엔드 구현. 스테이지 입출력·파이프라인·분산 실행·프로비넌스는 설계 제안
- [아티팩트 식별과 생성 계통 조회](plans/backend/artifact-provenance.md) · 승인 및 구현 완료
- [워크스페이스 설계 제안](plans/workspace-design-proposal.md): 가입 승인·멤버 역할·공간별 데이터셋 접근 범위 검토
- [워크스페이스 테이블 설계](db-schema/tables/workspace/README.md): V10·local 초기 공간 구현, 관리 화면·API·실제 DB 적용은 후속
- [다중 공간 데이터셋 결정](decisions/ADR-033-dataset-multiple-workspaces.md): 가입 공간 통합 목록·다중 공간 생성·local 두 공간, 관리 화면은 후속
- [공간별 독립 생성 결정](decisions/ADR-034-independent-dataset-creation.md): 현재 계약. 공간별 별도 ID·일괄 트랜잭션·미귀속 local 데이터 공통 공간 배정. ADR-033 공유 방침 대체
- [데이터셋 삭제 권한](decisions/ADR-035-dataset-deletion-authorization.md): 삭제 기능 권한·활성 멤버십·공간 운영자 또는 데이터셋 생성자 조건. 삭제 UI·이미지 처리는 제외
- [데이터셋 이미지 업로드](decisions/ADR-036-dataset-image-upload.md): 로컬 파일·원본명 DB 저장·데이터셋 내 중복 409·업로드 권한. 백엔드 구현, 프런트 취소
- [일반 설정 직접 관리](decisions/ADR-037-application-yaml-settings.md): DB 외 일반 설정은 application.yaml에 직접 작성, DB 접속 import 유지
- [이미지 썸네일](decisions/ADR-038-image-thumbnails.md): 업로드 시 동기 생성·권한 조회, 기존 이미지 소급 생성 제외
- [이미지 버전·작업 이력](decisions/ADR-039-image-version-history.md): 명시적 수정 업로드·기존 버전 삭제 표시·파일 보존·작업자 추적
- [이미지 기능 권한 분리](decisions/ADR-040-image-permissions.md): 이미지 read·upload·update·delete와 대상 접근 조건을 분리, 데이터셋 권한과 독립
- [이미지 선택 삭제](decisions/ADR-041-image-logical-deletion.md): 체크박스 선택·삭제 표시·파일 및 작업 이력 보존
- [이미지 설명 편집](decisions/ADR-042-image-descriptions.md): 파일별 설명 입력·변경 강조와 자동 선택·선택 변경 행 일괄 저장
- [데이터셋 관리 파일 탭](decisions/ADR-043-dataset-file-tabs.md): 이미지·데이터 파일 분리, 독립 권한·저장소와 수명 주기
- [데이터 파일 바이너리 업로드](decisions/ADR-044-data-file-binary-upload.md): 이미지 포함 모든 형식 허용, 썸네일 미관리
- [데이터 파일 저장명](decisions/ADR-045-data-file-storage-extension.md): UUID와 원본 확장자 보존, 기존 파일 경로 유지
- [폴더 업로드](decisions/ADR-046-folder-upload-original-paths.md): 이미지·데이터 파일의 선택 폴더부터 원본 상대 경로 보존
- [동일 호스트 Blue-Green 무중단 배포 제안](plans/blue-green-deployment.md)
- [배포 및 서버 설정 운영](operations/deployment.md): 호스트 서버의 비밀정보 YAML 관리, 외부 설정 추가 및 JAR 실행·배포 절차
- [agent의 제안](agent-suggestions.md): 승인 전 추가 기능·개선안을 분류별 목록으로 기록
- [공통 Python 실행기](decisions/ADR-062-common-python-plugin-runner.md): 단일 run 호출·포트 딕셔너리·필수 출력 검증·이미지 회전 샘플
- [프로세서 모듈 매니페스트](decisions/ADR-061-processor-module-manifest.md): 버전별 ID·계열·명시적 등록·DB 실행 환경 우선
- [스테이지 병렬 조정자](decisions/ADR-060-local-stage-parallel-coordinator.md): 동일 서버의 제한 병렬·분기 합류·인증 전달
- [스테이지 실행 엔진](decisions/ADR-059-stage-execution-engine.md): 공개 스테이지 동기·순차 실행, 파이썬 계약과 원자적 결과 확정
- [파이프라인 정의 저장](decisions/ADR-058-pipeline-definition-persistence.md): 공개 스테이지 배치·연결·버전 고정
- [파이프라인 테이블](db-schema/tables/pipeline/README.md): V34 정의 저장 7개 테이블
- [스테이지 편집·저장 결정](decisions/ADR-057-stage-flow-persistence.md): React Flow, V33 관계형 정의와 버전 고정
- [프로세서·스테이지 테이블](db-schema/tables/stage/README.md): V33 정의, V35 실행 이력, V48 GPU 임대와 V49 실행 이력 확장
- [플로우 편집 정의의 관계형 저장](plans/backend/pipeline-flow-persistence-design.md): 프로세서 → 스테이지 → 파이프라인 계층. 스테이지·파이프라인 편집·저장 구현, 실행 후속
- [권한 시스템 설계 제안](plans/authorization-design-proposal.md): RBAC, ALLOW/DENY 역할 확장 설계(미구현), API 권한 식별자, 토큰·DB 조회 정책 및 강한 통제 논의
- [개발 진척도 현황판](plans/README.md#개발-진척도-현황판): 전체 집계, 기능별 상태·완료 근거·남은 작업
- [프런트 단계 설계](plans/front/README.md): 화면 흐름, 코드 구성, API 연동 및 프런트 완료 조건
- [백엔드 단계 설계](plans/backend/README.md): 백엔드 기반·인증·업무 기능별 설계와 완료 조건
- [서비스 권한 검사 경계](decisions/ADR-026-service-permission-boundary.md): 선택적 서비스 권한 검사와 컨트롤러 퍼미션 체크 제거 (구현)
- [데이터셋 생성 계약](decisions/ADR-030-dataset-creation-contract.md): 생성 API·서버 UUID·로그인 작업자와 타임스탬프 기록
- [사용자 식별 체계](decisions/ADR-031-user-identity-fields.md): 내부 user_key·로그인 user_id·실명 username과 JWT·감사 참조
- [결정 기록](decisions): 채택한 주요 기술·구조 결정 (ADR)
- [문서 서식](templates): 설계 제안과 ADR 서식
- [폐기된 화면·메뉴 모듈 이력](archive/ui/README.md): 기존 UI의 API·테이블·스토리보드 통합 보관

## 카테고리 정의와 배치 기준

이 절은 새 문서의 저장 위치를 정하는 기준입니다. 제목에 붙은 “설계”, “정의”, “계획”보다 문서가 답하는 핵심 질문과 주된 사용 목적을 우선합니다. 상태는 별도로 표시하며 초안이라는 이유만으로 모두 `plans/`에 넣지 않습니다.

| 위치 | 성격·핵심 질문 | 포함할 내용 | 배치 경계 |
|---|---|---|---|
| `product/` | 제품 요구. 누구에게 무엇을 제공하는가? | 제품 목적, 기능 정의·범위, 업무 규칙과 사용자 시나리오 | 구현 순서는 plans, 화면 배치는 storyboards, HTTP 필드는 api |
| `plans/` | 개발 검토·실행 관리. 무엇을 검토하고 어떤 순서로 만들 것인가? | 로드맵, 사용자 지시용 작업계획, 대안이 있는 설계 제안, 기능별 목표·원리·완료 조건·진척·동작 검증 근거 | 현재 계약의 상세를 복제하지 않음. 작업 지시 단위는 루트, 프런트·백엔드 단계 상세는 front/backend |
| `storyboards/<기능>/` | 화면 설계. 사용자가 무엇을 보고 어떻게 조작하는가? | 화면·모달 배치, 요소별 동작, 이동, 입력·오류·빈 상태, PPTX·이미지 원본 | API·DB 구조와 구현 일정은 해당 기준 문서를 연결. 화면 초안도 이 위치에 보관 |
| `architecture/` | 시스템 구조. 구성요소가 어떤 책임과 경계로 협력하는가? | 현재 모듈·계층·의존 관계, 인증·설정·데이터 접근 경계와 확장 원칙 | 선택 이유는 decisions, 미채택 구조안은 plans, 실행 명령은 operations |
| `api/` | 외부 HTTP 계약. 클라이언트는 어떻게 요청하고 응답을 해석하는가? | 메서드·경로, 요청·응답, 인증·권한 요구, 상태 코드·오류와 호환성 | 내부 DAO·테이블 상세는 db-schema, 화면 동작은 storyboards. 미구현 계약 초안은 미제공 상태를 명시 |
| `db-schema/` | 데이터 계약. 무엇을 어떤 구조와 제약으로 저장하는가? | 공통 스키마 규칙, 업무별 테이블·컬럼·키·인덱스·관계·수명 주기 | 테이블 문서는 tables/<업무>/에 배치. 적용 명령·프로파일은 operations, 실행 SQL은 backend의 migration/seed |
| `operations/` | 실행·운영 절차. 환경에 어떻게 설정·배포·적용하고 복구하는가? | 서버 설정·비밀정보 관리 방식, 배포·DB 적용·백업·복구 절차와 실제 수행 기록 | 비밀값은 문서에 저장하지 않음. 기능 테스트 결과는 plans의 해당 단계, 기술 선택 이유는 decisions |
| `decisions/` | 중요한 결정의 근거·이력. 왜 이 대안을 채택했는가? | ADR의 맥락·대안·선택·영향·대체 관계 | 확정 계약·운영 절차를 장문으로 복제하지 않음. 대체된 ADR도 번호와 경로를 유지 |
| `archive/<기능>/` | 폐기 기능의 보존 기록. 무엇을 더 이상 사용하지 않는가? | 폐기된 API·스키마·화면 문서와 원본 자산, 폐기일·대체 문서·관련 ADR | 초안·검토 중·일시 보류 문서는 이동하지 않음. ADR과 운영 실행 기록은 원래 위치에서 이력을 유지 |
| `templates/` | 작성 서식. 같은 종류의 문서를 어떤 틀로 작성하는가? | ADR·설계 제안·단계 문서의 빈 서식과 작성 안내 | 실제 업무 내용을 채운 문서는 해당 카테고리에 저장 |
| `portfolio/` | 대외 설명 근거. 프로젝트를 지원 목적에 맞게 어떻게 설명하는가? | 공고 분석, 프로젝트 역량·성과 근거와 지원 문구 | 제품 요구·확정 계획으로 간주하지 않으며 기준 문서와 검증 기록을 연결 |
| `agent-suggestions.md` | 승인 전 추가 제안. 현재 요청 밖에서 검토할 개선은 무엇인가? | 제안 내용과 간단한 이유를 분류별 목록으로만 기록 | 지정 경로 유지. 승인된 계획·현재 작업 TODO와 중복 작성하지 않으며 기록 자체는 구현 승인 아님 |

`doc/README.md`는 전체 분류·공통 작성 규칙과 주요 문서의 진입점입니다. 루트 `README.md`는 프로젝트 소개·실행 안내, `AGENTS.md`는 저장소 작업 지침을 관리합니다. 특정 업무의 상세 내용을 이 세 문서에 누적하지 않습니다.

## 신규 문서 작성 순서

1. 같은 주제의 기준 문서가 있는지 먼저 확인합니다. 목적과 독자가 같으면 기존 문서를 갱신하고, 별도 검토·갱신 단위가 필요할 때 새 파일을 만듭니다.
2. 위 표에서 주된 목적에 맞는 카테고리를 선택합니다. 같은 업무의 계획·설계 제안·진척은 함께 작성할 수 있습니다. 요구사항·화면·API·DB·운영처럼 기준이 다른 내용은 각 소유 문서에 두고 링크합니다.
3. 경로는 기존 구조를 우선합니다. 파일명은 내용을 설명하는 영문 소문자·하이픈 형태를 사용하고, ADR-NNN과 stage-NN 등 기존 식별 규칙은 유지합니다. 화면 자산은 기능 폴더 안에서 기존 버전명 규칙을 따릅니다.
4. 종류·상태·작성일 또는 갱신일·관련 기준 문서를 식별할 수 있게 기록합니다. 승인 상태와 구현 상태가 다르면 각각 명시하고, 미정 항목은 별도로 남깁니다. ADR·단계·설계 제안은 해당 서식을 사용합니다.
5. 새 문서는 가까운 업무·카테고리 색인에 연결합니다. 별도 색인이 없으면 상위 색인에 연결하며, 주요 진입 문서는 이 문서에도 추가합니다. 업무상 이유 없이 빈 폴더나 새 최상위 카테고리를 미리 만들지 않습니다.
6. 이동·통합 시 본문·승인 상태·기준일·검증 근거·원본 자산을 보존하고 모든 참조와 상대 링크·앵커를 갱신합니다. 상태 전환 시 아래 기준으로 기준 문서도 함께 갱신합니다.

## 여러 성격이 섞인 경우와 상태 전환

한 사실의 상세는 한 기준 문서에서 관리합니다. 다른 문서는 목적에 필요한 요약과 링크만 둡니다. 예를 들어 “데이터셋 생성”은 다음처럼 배치합니다.

| 작성할 내용 | 위치 |
|---|---|
| 사용자가 데이터셋을 만드는 목적·입력 규칙·사용자 시나리오 | product의 기능 정의 또는 해당 업무 요구 문서 |
| 생성 기능의 작업 ID·선행 조건·완료 기준·미정 대안 | plans의 데이터셋 작업계획서 |
| 생성 페이지의 이름·설명 입력과 저장·취소·오류 배치 | storyboards/dataset-management |
| 생성 API의 경로·요청 필드·성공·실패 응답 | api의 해당 업무 계약 |
| 데이터셋 테이블·공통 컬럼·소유자 관계 | db-schema의 공통 규칙과 해당 업무 테이블 정의 |
| 소유·공유 구조 등 중요한 대안의 채택 근거 | decisions의 새 ADR |
| 스키마를 환경에 적용하는 순서와 실제 적용 결과 | operations의 마이그레이션·배포 문서 |

- 제안 승인: 원래 제안은 plans에서 상태·결정·결과 링크를 갱신합니다. 중요한 결정은 ADR에 기록하고 영향받는 제품·화면·기술 계약을 갱신합니다. 승인만으로 구현 완료로 표시하지 않습니다.
- 구현 완료: 실제 코드·검증을 확인한 뒤 현재 아키텍처·API·DB 정의와 해당 계획·단계의 완료 근거를 함께 갱신합니다. 운영 DB 적용 여부는 별도로 기록합니다.
- 보류·거부: 원래 문서에 상태와 이유를 남깁니다. 기능 자체가 폐기되지 않았다면 archive로 이동하지 않습니다.
- 기능 폐기: 현재 계약에서 제거 사실과 이력 링크를 표시하고 폐기 기능 문서·자산을 archive/<기능>로 모읍니다. ADR과 실제 운영 기록은 원래 위치에 유지합니다.

설계 논의가 확정 계약과 섞여 있는 기존 문서를 갱신할 때는 해당 부분의 상태를 먼저 확인합니다. 이번 분류 정의만으로 기존 초안·제안·구현 상태를 변경하지 않습니다.

2026-11-10: 루트 안내·작업 지침과 `doc/`의 Markdown 75개를 점검했습니다. 단계 문서를 `plans/front/`·`plans/backend/`로 통합하고 로드맵·현황판을 `plans/README.md`에 합쳤습니다. 폐기된 UI의 API·테이블·스토리보드는 `archive/ui/`로 모았습니다. 기존 정책·검증 이력과 원본 이미지는 보존했습니다.

## 기록 원칙

1. 기능 구현의 목표, 범위, 선행 조건, 핵심 개념과 완료 조건을 해당 단계 문서에 기록합니다.
2. 논의 중이거나 미확정인 내용은 `미결정`으로 표시하고, 채택한 결정은 근거와 영향까지 기록합니다.
3. 여러 단계에 영향을 주는 기술·구조 결정은 `decisions/`에 새 번호의 ADR로 남기고 관련 단계 문서에서 연결합니다.
4. 구현 상태는 실제 코드와 검증 결과를 확인한 뒤 갱신합니다. 실행하지 않은 검증을 완료로 기록하지 않습니다.
5. 아키텍처·API·제품 방향이 달라지면 해당 기준 문서와 영향을 받는 단계 문서를 함께 갱신합니다.
   개발 계획·설계 제안·단계별 기록과 진척은 `plans/`에서 통합 관리하며, 문서의 종류와 승인·구현 상태로 구분합니다.
6. 권한 모듈의 정책·구조 설계와 보완 논의는 현재 [권한 시스템 설계 제안](plans/authorization-design-proposal.md)에서 관리하고 추후 별도 설계 문서로 이관합니다. 스키마 정의는 [인증·권한 테이블 정의서](db-schema/tables/auth/README.md)에서 먼저 관리하며 제안서는 이를 링크합니다. 그 밖의 관련 문서는 제안서 링크와 현재 구현 상태·진행 상황을 기록하고 상세 설계는 중복 작성하지 않습니다.

문서는 한국어로 작성하고 코드, 명령어, 경로, API 식별자와 고유 기술명은 원문을 유지합니다.

단계 문서를 새로 만들 때는 [단계 기록 서식](templates/stage-record.md)을 사용합니다.

## 모델 추론 구현

- [스테이지 우선 모델 추론 결정](decisions/ADR-068-stage-first-model-inference.md)
- [모델 추론 실행 흐름](plans/backend/model-inference-workflow.md)
- [모델 추론 테이블](db-schema/tables/inference/README.md)
