# model_training_run 테이블 정의

- 목적: 모델 학습 접수와 상태·입력·파이프라인 실행 연결
- 데이터소스: app
- 상태 · V39 구현·테스트 및 별도 local 미리보기 DB 적용. V50에서 입력 준비 이력 확장
- 기준일 · 2026-12-28

| 컬럼 | 타입 | NULL | 의미 |
|---|---|---|---|
| run_id | VARCHAR(36) | 불가 | 학습 실행 UUID·PK |
| workspace_id | VARCHAR(36) | 불가 | 활성 공간 참조 |
| use_gpu | BOOLEAN | 허용 | V54에서 추가. 학습 전체 장치 정책. NULL은 프로세서별 기본값 사용 |
| name | VARCHAR(200) | 불가 | 사용자 학습 이름 |
| dataset_id | VARCHAR(36) | 불가 | 이미지 데이터셋 |
| dataset_version_id | VARCHAR(36) | 불가 | 고정 이미지 버전 |
| label_version_id | VARCHAR(36) | 불가 | 선택한 연관 라벨 버전 |
| label_artifact_id | VARCHAR(36) | 불가 | 접수 시 복사·확정한 labels.json/labels.csv 아티팩트 |
| image_artifact_id | VARCHAR(36) | 허용 | 준비 과정에서 확정한 이미지 아티팩트 FK |
| stage_version_id | VARCHAR(36) | 불가 | 공개 학습 스테이지 버전 |
| pipeline_run_id | VARCHAR(36) | 허용 | V59 추가. pipeline_run FK, UNIQUE. 신규 학습의 실행 및 복구 기준 |
| stage_run_id | VARCHAR(36) | 허용 | 스테이지 로그와 기존 실행 조회용 |
| status | VARCHAR(20) | 불가 | `ck_model_training_run_status`에서 QUEUED / PREPARING / RUNNING / SUCCEEDED / FAILED 허용 |
| preparing_instance_id | VARCHAR(36) | 허용 | 입력 준비를 선점한 [JVM](../stage/java-instance.md) FK |
| preparation_id | VARCHAR(36) | 허용 | 입력 준비 선점 ID |
| preparation_deadline_at | TIMESTAMP WITH TIME ZONE | 허용 | 입력 준비 기한 |
| error | VARCHAR(2000) | 허용 | 실패 원인 |
| started_at | TIMESTAMP WITH TIME ZONE | 허용 | 실행 풀에서 작업 시작한 시각 |
| finished_at | TIMESTAMP WITH TIME ZONE | 허용 | 종료 시각 |
| created_at | TIMESTAMP WITH TIME ZONE | 불가 | 접수 시각 |
| updated_at | TIMESTAMP WITH TIME ZONE | 불가 | 상태 갱신 시각 |
| created_by | VARCHAR(100) | 불가 | 요청자의 내부 user_key |
| updated_by | VARCHAR(100) | 불가 | 상태 갱신 작업자 user_key |

모든 값은 명시적으로 기록하며 기본값은 없습니다. FK는 workspace, dataset, dataset_version, artifact, stage_version, stage_run, pipeline_run, java_instance를 참조합니다. (label_version_id,dataset_version_id) 복합 FK는 dataset_label_version(label_version_id,version_id)를 참조하여 이미지 버전과 라벨 관계를 보장합니다. 모든 FK는 NO ACTION입니다. 감사 작업자 컬럼에는 사용자 FK를 두지 않습니다.

인덱스는 (workspace_id,created_at), stage_run_id, dataset_version_id입니다. 반복 실행을 허용하므로 같은 입력·스테이지 조합을 UNIQUE로 제한하지 않습니다. 라벨을 덮어써도 label_artifact_id의 접수 시점 내용은 변경하지 않습니다. 원본 이미지 바이트는 기존 데이터셋 버전·스테이지 입력 스냅샷 정책을 사용합니다.

신규 실행은 `QUEUED → PREPARING → RUNNING → SUCCEEDED/FAILED` 순서이며 준비 중에도 실패할 수 있습니다. RUNNING 전환과 pipeline_run_id 연결은 동시에 커밋합니다. 기존 실행 경로는 `QUEUED → RUNNING → SUCCEEDED/FAILED`이며 제출 실패 시 `QUEUED → FAILED`입니다. `stage_run_id`는 기존 경로에서 완료 시 연결되며 스테이지 접수 전 실패나 서버 중단 시 `NULL`일 수 있습니다. [V50](../../../../backend/src/main/resources/db/migration/app/V50__prepare_model_inputs.sql)이 추가한 컬럼은 기존 이력에서도 `NULL`을 허용합니다. `PREPARING` 선점과 확정 ID 재사용 구현은 [GPU-10](../../../plans/gpu-execution-implementation-plan.md#gpu-10-학습추론-입력과-실행-이력-연결)을 참조합니다.
