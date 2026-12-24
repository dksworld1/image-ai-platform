# `java_instance` 테이블 정의

- 종류 · app 데이터소스 테이블 정의
- 구현 · V48 스키마와 JVM 기동 등록
- 기준일 · 2026-12-24

JVM 기동마다 새 `instance_id`를 발급하고 이전 인스턴스의 행을 보존합니다. 호스트, PID, 프로세스 시작 시각과 Linux에서 확인한 부팅·PID 네임스페이스 식별값은 [기동 복구 설계](../../../decisions/ADR-095-java-instance-recovery.md)에서 사용합니다.

| 컬럼 | 형식 | NULL | 기본값 | 의미 |
|---|---|---|---|---|
| `instance_id` | `VARCHAR(36)` | 불가 | 없음 | 기동별 UUID·PK |
| `host_id` | `VARCHAR(255)` | 불가 | 없음 | 실행 호스트 식별값 |
| `boot_id` | `VARCHAR(100)` | 허용 | 없음 | OS 부팅 식별값 |
| `pid_namespace` | `VARCHAR(100)` | 허용 | 없음 | PID 네임스페이스 식별값 |
| `pid` | `BIGINT` | 불가 | 없음 | JVM의 OS 프로세스 ID. `CHECK (pid > 0)` |
| `process_started_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | 없음 | JVM의 OS 프로세스 시작 시각 |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` | 생성 시각 |
| `updated_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` | 수정 시각 |
| `created_by` | `VARCHAR(100)` | 불가 | `'0'` | 생성 작업자 |
| `updated_by` | `VARCHAR(100)` | 불가 | `'0'` | 수정 작업자 |

공통 감사 정보는 [공통 규칙](../../schema-rules.md)을 따릅니다. `instance_id`는 [GPU 임대](gpu-lease.md), [프로세서 대기](processor-run.md)와 [시도](processor-attempt.md), 학습·추론 입력 준비의 JVM FK가 참조합니다.
