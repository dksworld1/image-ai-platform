# model_training_run 테이블 정의

- 목적: 모델 학습 접수와 상태·입력·파이프라인 실행 연결
- 데이터소스: app
- 상태 · V63 포트별 입력 및 공개 버전 고정 구현
- 기준일 · 2026-12-30

| 컬럼 | 타입 | NULL | 의미 |
|---|---|---|---|
| run_id | VARCHAR(36) | 불가 | 학습 실행 UUID·PK |
| workspace_id | VARCHAR(36) | 불가 | 활성 공간 참조 |
| use_gpu | BOOLEAN | 허용 | V54에서 추가. 학습 전체 장치 정책. NULL은 프로세서별 기본값 사용 |
| name | VARCHAR(200) | 불가 | 사용자 학습 이름 |
| dataset_id | VARCHAR(36) | 허용 | 이미지 데이터셋 |
| dataset_version_id | VARCHAR(36) | 허용 | 고정 이미지 버전 |
| label_version_id | VARCHAR(36) | 허용 | 선택한 연관 라벨 버전 |
| label_artifact_id | VARCHAR(36) | 허용 | 접수 시 복사·확정한 labels.json/labels.csv 아티팩트 |
| image_artifact_id | VARCHAR(36) | 허용 | 준비 과정에서 확정한 이미지 아티팩트 FK |
| stage_version_id | VARCHAR(36) | 불가 | 공개 학습 스테이지 버전 |
| pipeline_version_id | VARCHAR(36) | 허용 | 선택한 공개 버전 FK. 기존 자동 구성 요청은 NULL |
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

포트별 접수에서 dataset_id와 dataset_version_id는 images 입력의 데이터셋 요약입니다. 라벨 버전과 복사본은 model_training_run_input에 기록합니다. 기존 접수의 라벨 컬럼은 호환을 위해 유지합니다.

인덱스는 (workspace_id,created_at), stage_run_id, dataset_version_id입니다. 반복 실행을 허용하므로 같은 입력·스테이지 조합을 UNIQUE로 제한하지 않습니다. 라벨을 덮어써도 label_artifact_id의 접수 시점 내용은 변경하지 않습니다. 원본 이미지 바이트는 기존 데이터셋 버전·스테이지 입력 스냅샷 정책을 사용합니다.

신규 실행은 `QUEUED → PREPARING → RUNNING → SUCCEEDED/FAILED` 순서이며 준비 중에도 실패할 수 있습니다. RUNNING 전환과 pipeline_run_id 연결은 동시에 커밋합니다. 기존 실행 경로는 `QUEUED → RUNNING → SUCCEEDED/FAILED`이며 제출 실패 시 `QUEUED → FAILED`입니다. `stage_run_id`는 기존 경로에서 완료 시 연결되며 스테이지 접수 전 실패나 서버 중단 시 `NULL`일 수 있습니다. [V50](../../../../backend/src/main/resources/db/migration/app/V50__prepare_model_inputs.sql)이 추가한 컬럼은 기존 이력에서도 `NULL`을 허용합니다. `PREPARING` 선점과 확정 ID 재사용 구현은 [GPU-10](../../../plans/gpu-execution-implementation-plan.md#gpu-10-학습추론-입력과-실행-이력-연결)을 참조합니다.

## model_training_run_input

V63부터 run_id와 pipeline_input_id를 복합 기본 키로 사용합니다. 각각 학습 실행과 선택한 파이프라인 입력을 참조합니다.

| 컬럼 | 의미 |
|---|---|
| source_type | artifact, dataset, labels |
| dataset_id, version_id | 데이터셋과 고정 버전 FK |
| dataset_kind | images, files, both |
| label_version_id | 접수 당시 라벨 버전 ID. 원본 삭제 후에도 보존 |
| artifact_id | 엔진에 전달하는 아티팩트 FK. 데이터셋 준비 전에는 NULL |
| created_at, updated_at, created_by, updated_by | 생성·수정 시각과 작업자 |
