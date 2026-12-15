# model_training_run 테이블 정의

- 목적: 모델 학습 접수와 상태·입력·스테이지 실행 연결
- 데이터소스: app
- 상태: V39 구현·테스트 및 별도 local 미리보기 DB 적용, 운영 미적용
- 기준일: 2026-12-14

| 컬럼 | 타입 | NULL | 의미 |
|---|---|---|---|
| run_id | VARCHAR(36) | 불가 | 학습 실행 UUID·PK |
| workspace_id | VARCHAR(36) | 불가 | 활성 공간 참조 |
| name | VARCHAR(200) | 불가 | 사용자 학습 이름 |
| dataset_id | VARCHAR(36) | 불가 | 이미지 데이터셋 |
| dataset_version_id | VARCHAR(36) | 불가 | 고정 이미지 버전 |
| label_version_id | VARCHAR(36) | 불가 | 선택한 연관 라벨 버전 |
| label_artifact_id | VARCHAR(36) | 불가 | 접수 시 복사·확정한 labels.json/labels.csv 아티팩트 |
| stage_version_id | VARCHAR(36) | 불가 | 공개 학습 스테이지 버전 |
| stage_run_id | VARCHAR(36) | 허용 | 실제 스테이지 호출 완료 후 연결하는 실행 ID |
| status | VARCHAR(20) | 불가 | QUEUED / RUNNING / SUCCEEDED / FAILED |
| error | VARCHAR(2000) | 허용 | 실패 원인 |
| started_at | TIMESTAMP WITH TIME ZONE | 허용 | 실행 풀에서 작업 시작한 시각 |
| finished_at | TIMESTAMP WITH TIME ZONE | 허용 | 종료 시각 |
| created_at | TIMESTAMP WITH TIME ZONE | 불가 | 접수 시각 |
| updated_at | TIMESTAMP WITH TIME ZONE | 불가 | 상태 갱신 시각 |
| created_by | VARCHAR(100) | 불가 | 요청자의 내부 user_key |
| updated_by | VARCHAR(100) | 불가 | 상태 갱신 작업자 user_key |

모든 값은 명시적으로 기록하며 기본값은 없습니다. FK는 workspace, dataset, dataset_version, artifact, stage_version, stage_run을 참조합니다. (label_version_id,dataset_version_id) 복합 FK는 dataset_label_version(label_version_id,version_id)를 참조하여 이미지 버전과 라벨 관계를 보장합니다. 모든 FK는 NO ACTION입니다. 감사 작업자 컬럼에는 사용자 FK를 두지 않습니다.

인덱스는 (workspace_id,created_at), stage_run_id, dataset_version_id입니다. 반복 실행을 허용하므로 같은 입력·스테이지 조합을 UNIQUE로 제한하지 않습니다. 라벨을 덮어써도 label_artifact_id의 접수 시점 내용은 변경하지 않습니다. 원본 이미지 바이트는 기존 데이터셋 버전·스테이지 입력 스냅샷 정책을 사용합니다.

상태는 QUEUED→RUNNING→SUCCEEDED/FAILED이며 제출 실패 시 QUEUED→FAILED입니다. stage_run_id는 완료 시 연결되며, 스테이지 접수 전 실패나 서버 중단 시 NULL일 수 있습니다. 자동 복구·재시도·취소 상태는 이번에 추가하지 않았습니다.
