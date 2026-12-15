# 모델 추론 테이블 정의

- 데이터소스: app
- 상태: V40 구현, 운영 미적용
- 기준일: 2026-12-14

## model_inference_run

| 컬럼 | 타입 | NULL | 의미 |
|---|---|---|---|
| run_id | VARCHAR(36) | 불가 | 실행 UUID·PK |
| workspace_id | VARCHAR(36) | 불가 | workspace FK |
| name | VARCHAR(200) | 불가 | 추론 이름 |
| stage_version_id | VARCHAR(36) | 불가 | 선택한 공개 stage_version FK |
| stage_run_id | VARCHAR(36) | 허용 | 완료 후 stage_run FK |
| status | VARCHAR(20) | 불가 | QUEUED / RUNNING / SUCCEEDED / FAILED CHECK |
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
| kind | VARCHAR(10) | 조건부 | images 또는 files |
| display_name | VARCHAR(1000) | 불가 | 접수 당시 데이터 이름·버전/아티팩트 표시 |
| created_at | TIMESTAMP WITH TIME ZONE | 불가 | 접수 시각 |
| updated_at | TIMESTAMP WITH TIME ZONE | 불가 | 수정 시각 |
| created_by | VARCHAR(100) | 불가 | 요청자의 user_key |
| updated_by | VARCHAR(100) | 불가 | 수정 작업자의 user_key |

CHECK: artifact_id만 지정하거나 dataset_id·version_id·kind를 모두 지정한다. dataset과 version 소속은 서비스가 확인한다. 선택 입력을 생략하면 행을 만들지 않는다. 인덱스: artifact_id, version_id.

두 테이블 모두 감사 4컬럼을 명시적으로 기록하며 기본값은 없다. 모든 FK는 NO ACTION이다. 감사 작업자 컬럼에는 사용자 FK를 두지 않는다. 입력 버전/아티팩트 FK는 대기 단계부터 삭제를 제한한다.

## 평가 라벨 입력 확장 · 2026-12-15

DDL 변경은 없다. 업무 API의 kind=labels·labelVersionId는 접수 시 AVAILABLE 라벨 스냅샷으로 변환한다. model_inference_input에는 기존 artifact_id만 저장하고 dataset_id/version_id/kind는 NULL이다. 원본 데이터셋/이미지 버전/라벨 버전·체크섬은 라벨 스냅샷 JSON에 보존한다. labelVersionId를 엔진에 직접 넘기지 않는다.
