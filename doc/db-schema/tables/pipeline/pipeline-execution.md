# 파이프라인 실행 테이블

- 데이터소스: app
- 마이그레이션: V53
- 공통 컬럼: 각 테이블에 created_at, updated_at, created_by, updated_by가 있으며 [감사 규칙](../../schema-rules.md)을 따릅니다.

| 테이블 | 주요 컬럼 및 제약 |
|---|---|
| pipeline_run | pipeline_run_id PK, pipeline_version_id·workspace_id FK, status, error, started_at, finished_at |
| pipeline_run_input | pipeline_run_input_id PK, pipeline_run_id·pipeline_input_id·artifact_id FK, 실행과 입력의 조합 유일 |
| pipeline_run_output | pipeline_run_output_id PK, pipeline_run_id·pipeline_output_id·artifact_id FK, 실행과 출력의 조합 유일 |

stage_run의 pipeline_run_id와 stage_node_id는 함께 NULL이거나 함께 지정합니다. 두 컬럼의 조합은 유일합니다. 독립 스테이지 실행은 두 값을 비워 둡니다. 아티팩트 파일을 이 테이블에서 복사하지 않습니다.
