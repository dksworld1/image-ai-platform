# 구현 기록 · 아티팩트 식별과 생성 계통 조회

- 종류 · 설계 및 구현 기록
- 상태 · 승인 및 구현 완료
- 작성일 · 2026-12-31
- 관련 문서 · [기존 모델 9절](../execution-pipeline-data-modeling.md#9-프로비넌스), [아티팩트 테이블](../../db-schema/tables/artifact/README.md), [학습](model-training-workflow.md), [추론](model-inference-workflow.md), [ADR-136](../../decisions/ADR-136-inference-pipeline.md)

## 문제와 목표

같은 형식의 모델이 여러 개일 때 사용자가 학습 이름, 실행 시각, 입력 버전, 생성자와 출력 포트로 구별하고 해당 모델을 사용한 추론까지 찾을 수 있어야 한다. 최종 선택과 엔진 전달 기준은 항상 전체 artifact_id다.

현재 artifact에 created_at, created_by, description, data_type, schema_name, schema_version이 있다. 선택창도 생성 시각을 표시하지만 업무 실행과 원본 버전은 보여 주지 않는다. created_at은 WRITING 행 생성 시각이다. 학습 접수·실행 종료 시각과 다를 수 있고 updated_at은 완료 시각의 대체값이 아니다.

## 범위와 제외 범위

학습·추론의 공용 입력 선택 모달, 계통 상세, 기존 데이터 복원과 신규 출처 기록을 다룬다. 파일 복제, 별도 그래프 DB, 전체 경로 사전 계산, 파일·이미지·행별 기여도 분석, 플러그인 계약 변경은 제외한다.

## 구현 설계

### 1. 선택 화면

기존 아티팩트 선택 드롭다운을 데이터셋 목록과 같은 그리드로 바꾼다. 현재 포트가 상단에 표시되고 선택한 행의 상세에서 출처를 확인한 뒤 적용한다. 행 높이와 스크롤, 마지막 열을 제외한 열 너비 조절은 [공통 그리드 기준](../front/design.md)을 따른다.

| 표시 이름 예시 | 종류 | 생성 원천 | 파이프라인 / 포트 | 생성 시각 예시 | 생성자 | ID 앞자리 |
|---|---|---|---|---|---|---|
| 숫자 분류 3차 · model | model | 학습 | 숫자 분류 v4 / model | 2026-12-30 15:21:03 | 김민수 | 5d2f03ab |
| 검증 세트 A · predictions | predictions | 추론 | 숫자 검증 v2 / predictions | 2026-12-30 16:02:18 | 김민수 | 90fa12cd |
| 손글씨 v7 · 이미지 | dataset | 데이터셋 | — | 2026-12-30 15:19:40 | 김민수 | a2d554dc |

- 기본 목록은 같은 공간의 AVAILABLE 전체다. 학습 모델 등 최종 출력만 보기, 중간 산출물 포함 여부, 종류·스키마·원천·생성자·기간 필터를 제공한다. 포트 이름만으로 타입을 강제하지 않는다.
- 학습·추론명, 파이프라인명, 데이터셋명, 설명, 전체 ID와 앞자리로 검색한다. 표시 이름은 권한이 있는 업무명과 포트 → 원본명과 버전 → 프로세서명과 포트 → 설명 → 종류와 짧은 ID 순으로 조합한다. 같은 이름이면 시각과 ID로 구별한다. 선택 후에도 요약을 유지한다.
- 시각은 오프셋 포함 API 값으로 받고 화면의 현지 시간대와 함께 표시한다. 상세에는 전체 ID 복사, 생성자, 형식, 파일 수·총 용량, 생성 시각, 업무 접수·종료 시각과 실행 링크를 제공한다. 파일 목록과 등록 당시 체크섬은 상세에서만 읽는다.
- 상세의 ‘생성 경로’와 ‘사용 이력’은 각각 한 단계씩 펼친다. 예를 들어 모델 → 학습 시도 → 학습 이미지 v7 및 라벨 v3, 모델 → 추론 A·B → 각 예측 결과로 이동한다. 사용 횟수나 가장 최근 소비자를 생성자로 오인하지 않는다.

### 2. DB 모델

기존 artifact의 생성 시각·생성자와 업무 이력의 name을 재사용한다. 같은 모델을 여러 추론이 참조할 수 있으므로 artifact에 최근 사용 업무 ID를 쓰지 않는다. 생성 출처 한 건을 고정하는 **artifact_provenance**만 추가한다. 연결은 실제 실행 테이블에서 가져온다.

| 컬럼 | 타입 및 제약 | 역할 |
|---|---|---|
| artifact_id | VARCHAR(36) PK, FK artifact | 아티팩트당 최대 한 건, 공간은 부모 기준 |
| origin_type | VARCHAR(24) NOT NULL | PROCESSOR_OUTPUT, DATASET_VERSION, LABEL_VERSION, IMPORT |
| attempt_output_id | VARCHAR(36) UNIQUE NULL | 실행 생성 시 processor_attempt_output의 실제 출력 행 |
| dataset_id, dataset_version_id | 각각 VARCHAR(36) NULL | 데이터셋·라벨 스냅샷의 원본 ID |
| dataset_name, dataset_version_no | VARCHAR(200), INTEGER NULL | 당시 데이터셋명과 버전 번호 |
| dataset_kind | VARCHAR(10) NULL | images, files, both |
| label_version_id, label_name, label_version_no | VARCHAR(36), VARCHAR(200), INTEGER NULL | 당시 라벨 정보 |
| recorded_via | VARCHAR(16) NOT NULL | CAPTURED 또는 BACKFILL |
| created_at, updated_at | TIMESTAMP WITH TIME ZONE NOT NULL | 출처 행 자체의 기록·수정 시각 |
| created_by, updated_by | VARCHAR(100) NOT NULL | 요청자 user_key 또는 이관 작업자 '0' |

- PROCESSOR_OUTPUT만 attempt_output_id를 필수로 갖는다. processor_attempt_output에 UNIQUE(attempt_output_id, artifact_id)를 추가하고 동일 두 컬럼의 복합 FK로 다른 결과에 잘못 연결되는 것을 차단한다. 이 경우 원본 스냅샷 컬럼은 NULL이다.
- DATASET_VERSION과 LABEL_VERSION은 원본 데이터셋 ID·버전 ID가 필수다. 전자는 kind가 필수이고 라벨 필드는 비운다. 후자는 label_version_id가 필수이고 kind는 비운다. 이름·번호는 생성 시점에 저장하고 과거에 확인되지 않는 값은 NULL로 둔다. 삭제 가능한 원본에는 삭제를 막는 FK를 추가하지 않는다. 저장 시 소속과 권한을 검사한다.
- IMPORT는 명시적인 외부 반입 경로에서만 사용한다. 출처를 모르는 과거 데이터는 행 없이 ‘출처 미확인’으로 표시한다. 위 조합은 CHECK로 제한한다. 데이터셋·라벨 스냅샷을 만든 업무와 그 스냅샷을 다시 사용한 업무를 분리한다.
- 아티팩트 등록 시간은 기존 created_at을 그대로 쓴다. 이관 시각이나 학습명을 새 생성 시각·설명으로 덮어쓰지 않는다. 업무명은 실행 이력 name 기준이며 정의 이름은 현재 이름, 버전은 실제 실행 버전으로 구분한다.
- 기존 V35의 시도 입출력 artifact_id 인덱스를 활용한다. 목록 정렬용 artifact(workspace_id,status,created_at,artifact_id), pipeline_run_input/output의 (artifact_id,pipeline_run_id), 원본 버전 역조회 인덱스는 기존 인덱스 중복과 실행 계획을 확인 후 추가한다.

### 3. 계통을 찾는 규칙

| 질문 | 조회 경로 |
|---|---|
| 어느 학습의 최종 모델인가 | pipeline_run_output.artifact_id → pipeline_output.output_name='model' → pipeline_run_id로 model_training_run.name 조회. 성공한 학습만 모델로 표시 |
| 어느 작업에서 만들어졌는가 | attempt_output_id → processor_attempt → processor_run.run_id → stage_run.run_id → stage_run.pipeline_run_id → pipeline_run → 같은 ID의 학습 또는 추론 이력 |
| 어떤 입력이 전달됐는가 | 같은 attempt_id의 processor_attempt_input → artifact_id → 그 입력의 출처를 반복 조회 |
| 어디에 재사용됐는가 | processor_attempt_input.artifact_id → 해당 시도 → processor_attempt_output. 파이프라인 접수만 된 사용은 pipeline_run_input에서 별도 표시 |
| 기존 실행은 어떻게 찾는가 | pipeline_run_id가 없는 업무만 stage_run_id와 stage_run_output으로 연결. 일반 파이프라인이나 독립 스테이지에는 업무명이 없을 수 있음 |

pipeline_run_output과 stage_run_output은 기존 아티팩트의 노출 포트다. 새로운 생성으로 기록하지 않는다. 동일 ID가 여러 포트에 노출되면 목록은 한 행, 상세는 모든 포트를 표시한다. 중간 출력은 생성 작업과 최종 출력 여부를 따로 표시한다. 실패한 시도에 전달된 입력은 사용 이력에 상태와 함께 표시하되 성공 산출물로 간주하지 않는다.

기존 제안의 provenance_input은 1차에서 별도 저장하지 않는다. 현재 엔진이 보장하는 사실은 시도에 **전달한 입력**까지다. 다중 출력에서 각 출력에 실제로 사용한 부분집합은 알 수 없다. 입력이 없는 시도는 정상적인 뿌리다. 향후 플러그인이 출력별 의존성을 명시할 때만 별도 관계를 검토한다.

### 4. 기록과 복구

- DatasetInputArtifactService.create와 LabelArtifactService.create에서 원본 정보를 읽은 시점에 고정한다. 아티팩트 생성·파일 등록·완료와 출처 기록은 동일 app 트랜잭션으로 커밋한다.
- StageRunService.commitOutputs에서 실제 attempt_output_id를 확보하고 파일·출력 연결과 출처를 함께 커밋한다. 파이프라인 종료까지 기다리지 않는다. 복구로 재진입하면 동일 출처는 재사용하고 누락만 채운다. 다른 출처와 충돌하면 덮어쓰지 않고 확정 실패로 남긴다.
- 기존 아티팩트 입력 선택은 출처를 변경하지 않는다. 소비 이력은 기존 실행 입력 행으로 충분하다. 출처를 기록하기 위한 주기적 DB 폴링은 추가하지 않는다.
- V65 Flyway migration에 구조를, app 공통 seed에 검증 가능한 기존 행의 일회성 이관 DML을 분리한다. 공통 seed 번호는 V66이다. 신규 쓰기와 이관 모두 PK 기준으로 중복을 막는다.
- 이관 순서는 유일한 실제 시도 출력 → model_training_run_input의 dataset/labels 원본 및 종전 학습의 image_artifact_id·label_artifact_id → model_inference_input의 dataset_id·version_id·kind와 resolved_artifact_id다. 단순 artifact 참조는 제외한다. 복수 후보가 서로 다르면 자동 지정하지 않는다.
- 이전 추론 라벨은 artifact_id만 남을 수 있다. 신뢰할 수 있는 image-label-mapping 스키마의 labels.json으로 원본을 검증하는 작업은 별도 이관 후보로 둔다. 일반 조회나 Flyway에서 파일을 읽지 않는다. 설명 문자열과 파일명으로 추정하지 않는다. 미확인 건도 선택할 수 있다.

### 5. 조회 API와 권한

- 공용 읽기 API는 GET /api/artifacts?workspaceId=…&q=…&originType=…&dataType=…&cursor=…&limit=50 및 GET /api/artifacts/{id}/provenance?direction=upstream|downstream&cursor=… 이다. 기존 업무별 /artifacts 계약은 유지한다. [ADR-051](../../decisions/ADR-051-in-process-artifact-lifecycle.md)의 내부 생성·변경 원칙을 유지하며 외부 쓰기 API는 열지 않는다.
- 목록은 created_at DESC, artifact_id DESC 커서로 조회한다. 원천·검색 조건을 적용한 고유 ID를 먼저 페이지 처리하고 해당 페이지의 요약을 일괄 조회한다. 파일·입력 전체 조인과 행별 추가 쿼리를 피한다. 동일 시각·다중 포트에서 중복이나 누락이 없어야 한다.
- 상세는 현재 아티팩트, 생성 실행과 버전, 포트가 있는 입력·출력 연결, 다음 커서와 출처 확인 상태를 반환한다. 한 단계당 기본 50건, 최대 100건으로 제한한다. 동일 시도·아티팩트는 ID로 합치되 포트별 간선은 보존한다. 이미 펼친 ID를 다시 순회하지 않는다.
- 활성 공간 멤버십과 pipeline:artifact:read를 먼저 검사한다. 학습·추론·실행·데이터셋·라벨은 각각 기존 조회 권한을 적용한다. 권한이 없는 이름·ID·링크·검색 매칭·개수도 노출하지 않는다. 원본 삭제 후 권한을 판단할 수 없으면 세부 정보를 숨긴다. 경로, 로그, 원문 요청, 비밀값은 반환하지 않는다.
- 제출 시 기존 접수 서비스가 공간·권한·AVAILABLE을 다시 확인한다. 저장된 계통은 실행 당시 등록 사실이다. 원본 참조 방식에서 이후 파일 내용이 변경되지 않았다는 보증은 아니다.

## 대안과 장단점

실행 테이블만 조회하면 기존 모델은 바로 찾지만 삭제된 원본의 이름을 보존하기 어렵다. 반대로 모든 조상·자손을 복제하면 재사용과 분기에서 쓰기 비용이 커진다. 출처 한 건과 기존 실행 간선을 결합하면 원본 보존과 탐색 비용을 분리할 수 있다.

## 구현 및 검증 계획

1. 기존 실행 테이블로 업무명·포트·시각을 조회하고 공용 선택 그리드에 연결한다. 같은 이름의 모델, 일반 실행, 과거 단일 스테이지, 다중 포트와 권한 필터를 검증한다.
2. 출처 테이블·신규 기록·기존 이관을 적용한다. 정상·롤백·재확정·원본 삭제·반복 이관에서 출처가 유실되거나 중복되지 않는지 확인한다.
3. 양방향 계통 상세를 연결한다. 숫자 이미지 학습 모델을 두 추론에 재사용하고 평가까지 연결해 원본 버전과 학습명은 동일하며 소비 경로만 두 갈래로 늘어나는지 검증한다. 분기·합류, 실패와 권한 회수, 페이지 경계 및 쿼리 수를 확인한다.

## 결정 및 결과

[ADR-137](../../decisions/ADR-137-artifact-provenance.md)을 채택했다. [테이블](../../db-schema/tables/artifact/README.md)과 [조회 API](../../api/api.md#아티팩트-조회와-계통)를 참조한다.

학습·추론 입력 모달은 그리드와 필터를 표시할 수 있게 가용 폭을 채운다. 계통 상세는 원래 화면의 선택을 유지하면서 한 단계씩 읽을 수 있도록 최대 900px 모달로 제공한다. 추론 결과 상단에는 확정 입력 → 실행 → 최종 파일이 있는 출력 순서로 요약한다.

[학습 결과](model-training-workflow.md#결과-보기의-실행-계통)에서는 파이프라인·스테이지·시도의 모든 입출력 버튼에서 상세를 연다. 선택한 아티팩트를 생성한 시도의 입력을 같은 학습 안에서 재귀적으로 따라가 원본부터 선택 결과까지 표시한다. 합류할 때 같은 아티팩트의 생성 과정은 한 번만 표시하며 포트별 연결은 유지한다. 이전 학습에서 만든 입력은 그 아티팩트의 계통 상세에서 이어서 탐색한다. 다중 출력의 각 경로는 해당 시도에 전달된 전체 입력 기준이다.

숫자 이미지 학습 모델의 원본 두 건과 추론·평가의 사용 연결 세 건, 역할별 검색 결과, 공간 격리, 이관 재실행을 통합 테스트로 검증했다. 이전 추론에서 원본 라벨 참조가 없는 경우에는 파일에서 추측하지 않는다.
