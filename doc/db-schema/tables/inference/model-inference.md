# 모델 추론 테이블 정의

- 데이터소스: app
- 상태 · V40 구현. V50에서 입력 준비와 확정 아티팩트 참조 추가
- 기준일 · 2026-12-31

## model_inference_run

| 컬럼 | 타입 | NULL | 의미 |
|---|---|---|---|
| run_id | VARCHAR(36) | 불가 | 실행 UUID·PK |
| workspace_id | VARCHAR(36) | 불가 | workspace FK |
| name | VARCHAR(200) | 불가 | 추론 이름 |
| stage_version_id | VARCHAR(36) | 불가 | 공개 스테이지 또는 predictions 출력 스테이지 FK |
| pipeline_version_id | VARCHAR(36) | 허용 | V64 공개 버전 FK |
| pipeline_run_id | VARCHAR(36) | 허용 | V64 실행 FK, UNIQUE |
| use_gpu | BOOLEAN | 허용 | V64 장치 정책, NULL이면 기본값 |
| stage_run_id | VARCHAR(36) | 허용 | 완료 후 stage_run FK |
| status | VARCHAR(20) | 불가 | `ck_model_inference_run_status`에서 QUEUED / PREPARING / RUNNING / SUCCEEDED / FAILED 허용 |
| preparing_instance_id | VARCHAR(36) | 허용 | 입력 준비를 선점한 [JVM](../stage/java-instance.md) FK |
| preparation_id | VARCHAR(36) | 허용 | 입력 준비 선점 ID |
| preparation_deadline_at | TIMESTAMP WITH TIME ZONE | 허용 | 입력 준비 기한 |
| error | VARCHAR(2000) | 허용 | 실패 원인 |
| started_at | TIMESTAMP WITH TIME ZONE | 허용 | 실행 시작 |
| finished_at | TIMESTAMP WITH TIME ZONE | 허용 | 실행 종료 |
| created_at | TIMESTAMP WITH TIME ZONE | 불가 | 접수 시각 |
| updated_at | TIMESTAMP WITH TIME ZONE | 불가 | 상태 갱신 시각 |
| created_by | VARCHAR(100) | 불가 | 요청자의 user_key |
| updated_by | VARCHAR(100) | 불가 | 상태 갱신 작업자의 user_key |

인덱스: (workspace_id,created_at), stage_run_id. 동일 입력의 반복 실행을 허용한다.

## model_inference_input

| 컬럼 | 타입 | NULL | 의미 |
|---|---|---|---|
| run_id | VARCHAR(36) | 불가 | model_inference_run FK·복합 PK |
| port_name | VARCHAR(100) | 불가 | 외부 입력 포트 이름·복합 PK |
| artifact_id | VARCHAR(36) | 조건부 | artifact FK |
| dataset_id | VARCHAR(36) | 조건부 | dataset FK |
| version_id | VARCHAR(36) | 조건부 | dataset_version FK |
| kind | VARCHAR(10) | 조건부 | images, files 또는 both |
| resolved_artifact_id | VARCHAR(36) | 허용 | 준비 과정에서 확정한 포트별 artifact FK |
| display_name | VARCHAR(1000) | 불가 | 접수 당시 데이터 이름·버전/아티팩트 표시 |
| created_at | TIMESTAMP WITH TIME ZONE | 불가 | 접수 시각 |
| updated_at | TIMESTAMP WITH TIME ZONE | 불가 | 수정 시각 |
| created_by | VARCHAR(100) | 불가 | 요청자의 user_key |
| updated_by | VARCHAR(100) | 불가 | 수정 작업자의 user_key |

원본 입력 CHECK는 `artifact_id`와 `dataset_id`·`version_id`·`kind` 중 하나의 형태만 허용합니다. `resolved_artifact_id`는 두 형태 모두에 기록할 수 있는 별도 FK입니다. 데이터셋과 버전 소속은 서비스가 확인하며 선택 입력을 생략하면 행을 만들지 않습니다. 원본 참조 조회 인덱스는 `artifact_id`, `version_id`입니다.

두 테이블 모두 감사 4컬럼을 명시적으로 기록하며 기본값은 없다. 모든 FK는 NO ACTION이다. 감사 작업자 컬럼에는 사용자 FK를 두지 않는다. 입력 버전/아티팩트 FK는 대기 단계부터 삭제를 제한한다.

## 평가 라벨 입력 확장 · 2026-12-15

DDL 변경은 없다. 업무 API의 kind=labels·labelVersionId는 접수 시 AVAILABLE 라벨 스냅샷으로 변환한다. model_inference_input에는 기존 artifact_id만 저장하고 dataset_id/version_id/kind는 NULL이다. 원본 데이터셋/이미지 버전/라벨 버전·체크섬은 라벨 스냅샷 JSON에 보존한다. labelVersionId를 엔진에 직접 넘기지 않는다.

## 입력 준비 이력 — V50

[V50](../../../../backend/src/main/resources/db/migration/app/V50__prepare_model_inputs.sql)이 추가한 선점 정보와 확정 아티팩트 ID는 기존 이력에서도 `NULL`을 허용합니다. `PREPARING` 선점과 확정 ID 재사용 구현은 [GPU-10](../../../plans/gpu-execution-implementation-plan.md#gpu-10-학습추론-입력과-실행-이력-연결)을 참조합니다.
