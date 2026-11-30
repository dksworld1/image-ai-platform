# `processor_version` 테이블 정의

- 목적: 프로세서 버전과 플러그인 고정 설정
- 상태: V33 구현, local·테스트 DB 적용. 운영 미적용
- 데이터소스: app
- 기준일: 2026-11-30

## 컬럼

| 컬럼 | 형식 | NULL | 기본값 |
|---|---|---|---|
| `processor_version_id` | `VARCHAR(36)` | 불가 | `없음` |
| `processor_id` | `VARCHAR(36)` | 불가 | `없음` |
| `version_no` | `INTEGER` | 불가 | `없음` |
| `status` | `VARCHAR(20)` | 불가 | `없음` |
| `execution_type` | `VARCHAR(30)` | 불가 | `없음` |
| `code_ref` | `VARCHAR(500)` | 불가 | `없음` |
| `entry_point` | `VARCHAR(500)` | 불가 | `없음` |
| `runtime_ref` | `VARCHAR(200)` | 불가 | `없음` |
| `contract_version` | `VARCHAR(30)` | 불가 | `없음` |
| `parameter_defaults_json` | `CLOB` | 불가 | `없음` |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `updated_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `created_by` | `VARCHAR(100)` | 불가 | `'0'` |
| `updated_by` | `VARCHAR(100)` | 불가 | `'0'` |

## 키·참조·제약

- `PRIMARY KEY (processor_version_id)`
- `UNIQUE(processor_id,version_no)`
- `CONSTRAINT fk_processor_version_processor_id FOREIGN KEY (processor_id) REFERENCES processor(processor_id) ON DELETE NO ACTION ON UPDATE NO ACTION`

공통 감사 필드는 [공통 규칙](../../schema-rules.md)을 따릅니다. 생성 정보는 저장·복사 정책에 맞게 보존하며 사용자 작업자는 서버가 확인한 user_key입니다.
