# `processor_output` 테이블 정의

- 목적: 프로세서 출력 포트
- 상태: V33 구현, local·테스트 DB 적용. 운영 미적용
- 데이터소스: app
- 기준일: 2026-11-30

## 컬럼

| 컬럼 | 형식 | NULL | 기본값 |
|---|---|---|---|
| `processor_output_id` | `VARCHAR(36)` | 불가 | `없음` |
| `processor_version_id` | `VARCHAR(36)` | 불가 | `없음` |
| `port_name` | `VARCHAR(100)` | 불가 | `없음` |
| `description` | `VARCHAR(2000)` | 허용 | `없음` |
| `constraints_json` | `CLOB` | 허용 | `없음` |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `updated_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `created_by` | `VARCHAR(100)` | 불가 | `'0'` |
| `updated_by` | `VARCHAR(100)` | 불가 | `'0'` |

## 키·참조·제약

- `PRIMARY KEY (processor_output_id)`
- `UNIQUE(processor_version_id,port_name)`
- `CONSTRAINT fk_processor_output_processor_version_id FOREIGN KEY (processor_version_id) REFERENCES processor_version(processor_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION`

공통 감사 필드는 [공통 규칙](../../schema-rules.md)을 따릅니다. 생성 정보는 저장·복사 정책에 맞게 보존하며 사용자 작업자는 서버가 확인한 user_key입니다.

실행 엔진은 constraints_json의 dataType·schemaName·schemaVersion을 결과 아티팩트 메타데이터로 사용합니다. dataType 미지정 시 files이며 schemaName·schemaVersion은 함께 지정해야 합니다. 실제 파일 내용·상세 스키마 검증은 프로세서 책임입니다.

## 공통 실행 계약 2

매니페스트의 출력 required(Boolean)를 constraints_json.required에 저장합니다. true는 최소 파일 1개, false는 빈 목록을 허용합니다. 기존 행에 값이 없으면 true로 취급합니다. 모든 출력 포트 키는 필수이며, 빈 선택 출력은 아티팩트·시도 출력·스테이지 출력 행을 만들지 않습니다. description은 매니페스트의 포트 설명입니다. 추가 컬럼은 없습니다.
