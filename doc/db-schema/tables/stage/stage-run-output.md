# `stage_run_output` 테이블 정의

- 목적: 스테이지 전체 성공 시 노출하는 최종 출력
- 상태: V35 구현·테스트 및 local DB 적용. 운영 미적용
- 데이터소스: app
- 기준일: 2026-12-01

## 컬럼

| 컬럼 | 형식 | NULL | 기본값 |
|---|---|---|---|
| `run_output_id` | `VARCHAR(36)` | 불가 | `없음` |
| `run_id` | `VARCHAR(36)` | 불가 | `없음` |
| `stage_output_id` | `VARCHAR(36)` | 불가 | `없음` |
| `artifact_id` | `VARCHAR(36)` | 불가 | `없음` |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `updated_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `created_by` | `VARCHAR(100)` | 불가 | `'0'` |
| `updated_by` | `VARCHAR(100)` | 불가 | `'0'` |

## 키·참조·제약

- `PRIMARY KEY (run_output_id)`
- `FOREIGN KEY (run_id) REFERENCES stage_run(run_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `FOREIGN KEY (stage_output_id) REFERENCES stage_output(stage_output_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `FOREIGN KEY (artifact_id) REFERENCES artifact(artifact_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `UNIQUE(run_id,stage_output_id)`
- 인덱스: `idx_stage_run_output_artifact(artifact_id)`

공통 감사 정보는 [공통 규칙](../../schema-rules.md)을 따릅니다. 실행 요청자·작업자는 서버가 확인한 user_key입니다. 공개 스테이지·프로세서 버전과 실제 아티팩트를 참조하고 부모 삭제에 연쇄 삭제하지 않습니다. 소속과 바인딩 대응은 실행 서비스가 검사합니다.

프로세서의 중간 출력은 이 테이블에 즉시 등록하지 않습니다. 모든 프로세서가 성공한 뒤 전체 최종 출력과 stage_run 성공을 함께 커밋합니다. 실패한 실행은 이 테이블에 부분 결과를 노출하지 않습니다.
