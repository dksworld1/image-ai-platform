# 파이프라인 실행 테이블

V55에서 nullable BOOLEAN 컬럼을 추가했다. pipeline_run.use_gpu는 전체 실행의 장치 정책이다. FALSE는 CPU 전용, TRUE는 GPU 허용, NULL은 프로세서별 기본값이다. TRUE와 NULL일 때는 gpu_required가 TRUE인 프로세서만 GPU를 사용한다. 실제 장치는 processor_run.use_gpu에 저장한다.

- 데이터소스: app
- 마이그레이션: V53
- 공통 컬럼: 각 테이블에 created_at, updated_at, created_by, updated_by가 있으며 [감사 규칙](../../schema-rules.md)을 따릅니다.

| 테이블 | 주요 컬럼 및 제약 |
|---|---|
| pipeline_run | pipeline_run_id PK, pipeline_version_id·workspace_id FK, status, error, started_at, finished_at |
| pipeline_run_input | pipeline_run_input_id PK, pipeline_run_id·pipeline_input_id·artifact_id FK, 실행과 입력의 조합 유일 |
| pipeline_run_output | pipeline_run_output_id PK, pipeline_run_id·pipeline_output_id·artifact_id FK, 실행과 출력의 조합 유일 |

stage_run의 pipeline_run_id와 stage_node_id는 함께 NULL이거나 함께 지정합니다. 두 컬럼의 조합은 유일합니다. 독립 스테이지 실행은 두 값을 비워 둡니다. 아티팩트 파일을 이 테이블에서 복사하지 않습니다.

V57에서 pipeline_run.execution_mode VARCHAR(10) NOT NULL을 추가합니다. NATIVE 또는 DOCKER로 고정하며 기존 실행은 NATIVE입니다. 장치 선택과 독립적으로 후속 노드에서 재사용합니다.
