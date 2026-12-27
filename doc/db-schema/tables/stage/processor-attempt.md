# `processor_attempt` 테이블 정의

- 목적: 파이썬 실행 시도·종료 코드·제한된 로그
- 상태: V35 구현·테스트 및 local DB 적용. V49에서 GPU 실행 식별 정보·기한과 `FINALIZING` 추가
- 데이터소스: app
- 기준일: 2026-12-24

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
| `host_id` | `VARCHAR(255)` | 허용 | `없음` |
| `owner_instance_id` | `VARCHAR(36)` | 허용 | `없음` |
| `work_root_key` | `VARCHAR(100)` | 허용 | `없음` |
| `work_relative_path` | `VARCHAR(1024)` | 허용 | `없음` |
| `prepared_at` | `TIMESTAMP WITH TIME ZONE` | 허용 | `없음` |
| `monitor_executable` | `TEXT` | 허용 | `없음` |
| `execution_os` | `VARCHAR(20)` | 허용 | `없음` |
| `execution_group_type` | `VARCHAR(20)` | 허용 | `없음` |
| `execution_group_id` | `VARCHAR(36)` | 허용 | `없음` |
| `process_id` | `BIGINT` | 허용 | `없음` |
| `process_started_at` | `TIMESTAMP WITH TIME ZONE` | 허용 | `없음` |
| `execution_deadline_at` | `TIMESTAMP WITH TIME ZONE` | 허용 | `없음` |
| `termination_requested_at` | `TIMESTAMP WITH TIME ZONE` | 허용 | `없음` |
| `execution_finished_at` | `TIMESTAMP WITH TIME ZONE` | 허용 | `없음` |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `updated_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `created_by` | `VARCHAR(100)` | 불가 | `'0'` |
| `updated_by` | `VARCHAR(100)` | 불가 | `'0'` |

## 키·참조·제약

- `PRIMARY KEY (attempt_id)`
- `FOREIGN KEY (processor_run_id) REFERENCES processor_run(processor_run_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `FOREIGN KEY (owner_instance_id) REFERENCES java_instance(instance_id)`
- `UNIQUE(processor_run_id,attempt_number)`
- `UNIQUE(execution_group_id)`
- `CHECK(attempt_number > 0)`
- `ck_processor_attempt_status`는 `STARTING`, `RUNNING`, `FINALIZING`, `SUCCEEDED`, `FAILED`, `TIMED_OUT`을 허용합니다.
- `ck_processor_attempt_group`은 `execution_os`와 `execution_group_type`이 함께 `NULL`이거나 `LINUX`·`SYSTEMD` 또는 `WINDOWS`·`WINDOWS_JOB`, 두 OS의 `DOCKER` 조합이도록 제한합니다.
- 인덱스 `idx_processor_attempt_deadline(status, execution_deadline_at)`

공통 감사 정보는 [공통 규칙](../../schema-rules.md)을 따릅니다. 실행 요청자·작업자는 서버가 확인한 user_key입니다. 공개 스테이지·프로세서 버전과 실제 아티팩트를 참조하고 부모 삭제에 연쇄 삭제하지 않습니다. 소속과 바인딩 대응은 실행 서비스가 검사합니다.

기존 CPU 실행은 시도 번호 `1`을 사용합니다. `stdout_text`·`stderr_text`는 각각 설정된 바이트 수까지 캡처한 UTF-8 로그이며 기본 한도는 65,536바이트입니다. 상태와 출력 바인딩은 성공 확정 트랜잭션에서 함께 저장합니다.

V49의 실행 이력 컬럼은 기존 시도의 `NULL`을 허용합니다. `work_root_key`와 `work_relative_path`는 작업 디렉터리의 저장 루트와 상대 경로를 식별합니다. `prepared_at`은 준비 완료, `execution_deadline_at`은 절대 실행 기한, `termination_requested_at`은 종료 요청, `execution_finished_at`은 실제 실행 종료 시각입니다. `finished_at`은 시도 상태 확정 시각으로 별도 보존합니다. `FINALIZING`과 반납 후 복구 기준은 [GPU 실행 설계](../../../plans/backend/gpu-lease-design.md#결과-확정과-gpu-반납)를 참조합니다.

## V57 Docker 시도

- docker_daemon_id와 docker_image_id는 VARCHAR(128), container_id는 VARCHAR(64)이며 데몬과 컨테이너 ID 조합은 고유합니다.
- execution_approved_at, container_deleted_at, container_cleaned_at, container_last_absent_confirmed_at, container_absent_since, container_last_checked_at은 nullable TIMESTAMP WITH TIME ZONE입니다.
- container_cleanup_reason은 nullable VARCHAR(24)이며 REMOVED 또는 ABSENT_CONFIRMED입니다. container_absence_count는 INTEGER NOT NULL DEFAULT 0입니다.
- [정리 및 재발견 기준](../../../plans/backend/docker-plugin-runtime.md)을 따릅니다.
