# `stage_run_input` 테이블 정의

- 목적: 실제 외부 입력 아티팩트와 원본 데이터셋 버전
- 상태: V35 구현·테스트 및 local DB 적용. 운영 미적용
- 데이터소스: app
- 기준일: 2026-12-01

## 컬럼

| 컬럼 | 형식 | NULL | 기본값 |
|---|---|---|---|
| `run_input_id` | `VARCHAR(36)` | 불가 | `없음` |
| `run_id` | `VARCHAR(36)` | 불가 | `없음` |
| `stage_input_id` | `VARCHAR(36)` | 불가 | `없음` |
| `artifact_id` | `VARCHAR(36)` | 불가 | `없음` |
| `dataset_id` | `VARCHAR(36)` | 허용 | `없음` |
| `dataset_version_id` | `VARCHAR(36)` | 허용 | `없음` |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `updated_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `created_by` | `VARCHAR(100)` | 불가 | `'0'` |
| `updated_by` | `VARCHAR(100)` | 불가 | `'0'` |

## 키·참조·제약

- `PRIMARY KEY (run_input_id)`
- `FOREIGN KEY (run_id) REFERENCES stage_run(run_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `FOREIGN KEY (stage_input_id) REFERENCES stage_input(stage_input_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `FOREIGN KEY (artifact_id) REFERENCES artifact(artifact_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `FOREIGN KEY (dataset_id) REFERENCES dataset(dataset_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `FOREIGN KEY (dataset_version_id) REFERENCES dataset_version(version_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `UNIQUE(run_id,stage_input_id)`
- `CHECK ((dataset_id IS NULL AND dataset_version_id IS NULL) OR (dataset_id IS NOT NULL AND dataset_version_id IS NOT NULL))`
- 인덱스: `idx_stage_run_input_artifact(artifact_id)`

공통 감사 정보는 [공통 규칙](../../schema-rules.md)을 따릅니다. 실행 요청자·작업자는 서버가 확인한 user_key입니다. 공개 스테이지·프로세서 버전과 실제 아티팩트를 참조하고 부모 삭제에 연쇄 삭제하지 않습니다. 소속과 바인딩 대응은 실행 서비스가 검사합니다.
