# `pipeline_input` 테이블 정의

- 목적: 파이프라인 외부 입력
- 상태: V34 구현, local·테스트 DB 적용. 운영 미적용
- 데이터소스: app
- 기준일: 2026-11-30

## 컬럼

| 컬럼 | 형식 | NULL | 기본값 |
|---|---|---|---|
| `pipeline_input_id` | `VARCHAR(36)` | 불가 | `없음` |
| `pipeline_version_id` | `VARCHAR(36)` | 불가 | `없음` |
| `input_name` | `VARCHAR(100)` | 불가 | `없음` |
| `description` | `VARCHAR(2000)` | 허용 | `없음` |
| `position_x` | `DECIMAL(18,4)` | 불가 | `없음` |
| `position_y` | `DECIMAL(18,4)` | 불가 | `없음` |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `updated_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `created_by` | `VARCHAR(100)` | 불가 | `'0'` |
| `updated_by` | `VARCHAR(100)` | 불가 | `'0'` |

## 키·참조·제약

- `PRIMARY KEY (pipeline_input_id)`
- `CONSTRAINT fk_pipeline_input_pipeline_version_id FOREIGN KEY (pipeline_version_id) REFERENCES pipeline_version(pipeline_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `UNIQUE(pipeline_version_id,input_name)`

[공통 감사 규칙](../../schema-rules.md)을 따릅니다. 같은 정의 버전·워크스페이스 소속, 공개 스테이지 참조, 포트 소속, 입력 공급원 중복·DAG는 저장 서비스가 검사합니다. 공개 정의는 수정하지 않습니다. 노드 참조는 stage_version과 그 외부 포트이며 processor 포트를 직접 참조하지 않습니다.
