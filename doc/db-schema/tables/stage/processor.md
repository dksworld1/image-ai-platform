# `processor` 테이블 정의

- 목적: 재사용 프로세서
- 상태: V33 구현, local·테스트 DB 적용. 운영 미적용
- 데이터소스: app
- 기준일: 2026-11-30

## 컬럼

| 컬럼 | 형식 | NULL | 기본값 |
|---|---|---|---|
| `processor_id` | `VARCHAR(36)` | 불가 | `없음` |
| `family_id` | `VARCHAR(150)` | 허용 | `없음` |
| `workspace_id` | `VARCHAR(36)` | 불가 | `없음` |
| `name` | `VARCHAR(200)` | 불가 | `없음` |
| `description` | `VARCHAR(2000)` | 허용 | `없음` |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `updated_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `created_by` | `VARCHAR(100)` | 불가 | `'0'` |
| `updated_by` | `VARCHAR(100)` | 불가 | `'0'` |

## 키·참조·제약

- `PRIMARY KEY (processor_id)`
- `CONSTRAINT fk_processor_workspace_id FOREIGN KEY (workspace_id) REFERENCES workspace(workspace_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- 인덱스: `idx_processor_workspace_id(workspace_id)`

공통 감사 필드는 [공통 규칙](../../schema-rules.md)을 따릅니다. 생성 정보는 저장·복사 정책에 맞게 보존하며 사용자 작업자는 서버가 확인한 user_key입니다.

## 매니페스트 계열 — V36

family_id는 모듈 계열 식별자이며 UNIQUE(workspace_id,family_id)입니다. 기존 자료는 NULL, 새 매니페스트 등록에서는 필수입니다. processor_id UUID는 유지합니다. 같은 계열의 새 버전 등록 시 표시 이름·설명은 갱신할 수 있지만 생성 감사 정보는 보존합니다. 상세는 [ADR-061](../../../decisions/ADR-061-processor-module-manifest.md)을 따릅니다.
