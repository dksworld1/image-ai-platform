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
| `module_id` | `VARCHAR(200)` | 허용 | `없음` |
| `module_version` | `VARCHAR(100)` | 허용 | `없음` |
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

## 매니페스트 버전 — V36

module_id는 버전별 고유 패키지 ID이며 module_version은 배포 버전 문자열입니다. processor_version_id는 내부 UUID, version_no는 계열 내 증가 번호로 별도 유지합니다. 기존 자료는 두 필드 모두 NULL을 허용하고 새 등록은 모두 필수입니다. 두 필드는 함께 NULL이거나 함께 NOT NULL이어야 하며 UNIQUE(processor_id,module_id), UNIQUE(processor_id,module_version)를 둡니다. API는 추가로 같은 공간의 다른 계열에 같은 module_id를 등록하지 못하도록 공간 잠금 아래 검사합니다. 동일 패키지를 다른 공간에 등록하는 것은 허용합니다.

runtime_ref는 DB의 실행 환경 선택값입니다. 매니페스트의 선택적 runtimeRef 힌트는 이 컬럼을 덮어쓰거나 누락을 대체하지 않습니다. 공개 버전 등록 후에는 기존 실행 정보·포트·기본값을 재등록으로 변경하지 않습니다.

현재 Python 실행 contract_version은 문자열 `2`이며 공통 실행기가 플러그인의 run 함수를 호출합니다. 계약 1 직접 실행은 지원하지 않습니다. [ADR-062](../../../decisions/ADR-062-common-python-plugin-runner.md).
