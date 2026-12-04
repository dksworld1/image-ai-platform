# `processor_run` 테이블 정의

- 목적: 배치 노드별 실행 상태와 실제 합성 매개변수
- 상태: V35 구현·테스트 및 local DB 적용. 운영 미적용
- 데이터소스: app
- 기준일: 2026-12-01

## 컬럼

| 컬럼 | 형식 | NULL | 기본값 |
|---|---|---|---|
| `processor_run_id` | `VARCHAR(36)` | 불가 | `없음` |
| `run_id` | `VARCHAR(36)` | 불가 | `없음` |
| `processor_node_id` | `VARCHAR(36)` | 불가 | `없음` |
| `processor_version_id` | `VARCHAR(36)` | 불가 | `없음` |
| `status` | `VARCHAR(20)` | 불가 | `없음` |
| `parameters_json` | `CLOB` | 불가 | `없음` |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `updated_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `created_by` | `VARCHAR(100)` | 불가 | `'0'` |
| `updated_by` | `VARCHAR(100)` | 불가 | `'0'` |

## 키·참조·제약

- `PRIMARY KEY (processor_run_id)`
- `FOREIGN KEY (run_id) REFERENCES stage_run(run_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `FOREIGN KEY (processor_node_id) REFERENCES stage_processor_node(processor_node_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `FOREIGN KEY (processor_version_id) REFERENCES processor_version(processor_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `UNIQUE(run_id,processor_node_id)`
- `CHECK(status IN ('WAITING','RUNNING','SUCCEEDED','FAILED','SKIPPED'))`
- 인덱스: `idx_processor_run_version(processor_version_id)`

공통 감사 정보는 [공통 규칙](../../schema-rules.md)을 따릅니다. 실행 요청자·작업자는 서버가 확인한 user_key입니다. 공개 스테이지·프로세서 버전과 실제 아티팩트를 참조하고 부모 삭제에 연쇄 삭제하지 않습니다. 소속과 바인딩 대응은 실행 서비스가 검사합니다.
