# `processor_attempt` 테이블 정의

- 목적: 파이썬 실행 시도·종료 코드·제한된 로그
- 상태: V35 구현·테스트 및 local DB 적용. 운영 미적용
- 데이터소스: app
- 기준일: 2026-12-01

## 컬럼

| 컬럼 | 형식 | NULL | 기본값 |
|---|---|---|---|
| `attempt_id` | `VARCHAR(36)` | 불가 | `없음` |
| `processor_run_id` | `VARCHAR(36)` | 불가 | `없음` |
| `attempt_number` | `INTEGER` | 불가 | `없음` |
| `status` | `VARCHAR(20)` | 불가 | `없음` |
| `exit_code` | `INTEGER` | 허용 | `없음` |
| `stdout_text` | `CLOB` | 불가 | `없음` |
| `stderr_text` | `CLOB` | 불가 | `없음` |
| `error` | `VARCHAR(2000)` | 허용 | `없음` |
| `started_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `없음` |
| `finished_at` | `TIMESTAMP WITH TIME ZONE` | 허용 | `없음` |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `updated_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `created_by` | `VARCHAR(100)` | 불가 | `'0'` |
| `updated_by` | `VARCHAR(100)` | 불가 | `'0'` |

## 키·참조·제약

- `PRIMARY KEY (attempt_id)`
- `FOREIGN KEY (processor_run_id) REFERENCES processor_run(processor_run_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `UNIQUE(processor_run_id,attempt_number)`
- `CHECK(attempt_number > 0)`
- `CHECK(status IN ('RUNNING','SUCCEEDED','FAILED','TIMED_OUT'))`

공통 감사 정보는 [공통 규칙](../../schema-rules.md)을 따릅니다. 실행 요청자·작업자는 서버가 확인한 user_key입니다. 공개 스테이지·프로세서 버전과 실제 아티팩트를 참조하고 부모 삭제에 연쇄 삭제하지 않습니다. 소속과 바인딩 대응은 실행 서비스가 검사합니다.

초기는 시도 번호 1만 생성하며 자동 재시도하지 않습니다. stdout_text·stderr_text는 각각 설정된 바이트 수까지 캡처한 UTF-8 로그이며 기본 한도는 65,536바이트입니다. 상태와 출력 바인딩은 성공 확정 트랜잭션에서 함께 저장합니다.
