# `stage_run` 테이블 정의

- 목적: 고정 스테이지 버전의 실행 요청·상태·오류·요청자
- 상태: V35 구현·테스트 및 local DB 적용. 운영 미적용
- 데이터소스: app
- 기준일: 2026-12-01

## 컬럼

| 컬럼 | 형식 | NULL | 기본값 |
|---|---|---|---|
| `run_id` | `VARCHAR(36)` | 불가 | `없음` |
| `stage_version_id` | `VARCHAR(36)` | 불가 | `없음` |
| `workspace_id` | `VARCHAR(36)` | 불가 | `없음` |
| `status` | `VARCHAR(20)` | 불가 | `없음` |
| `error` | `VARCHAR(2000)` | 허용 | `없음` |
| `started_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `없음` |
| `finished_at` | `TIMESTAMP WITH TIME ZONE` | 허용 | `없음` |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `updated_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `created_by` | `VARCHAR(100)` | 불가 | `'0'` |
| `updated_by` | `VARCHAR(100)` | 불가 | `'0'` |
| `execution_owner_instance_id` | `VARCHAR(36)` | 허용 | `없음` |

## 키·참조·제약

- `PRIMARY KEY (run_id)`
- `FOREIGN KEY (stage_version_id) REFERENCES stage_version(stage_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `FOREIGN KEY (workspace_id) REFERENCES workspace(workspace_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `FOREIGN KEY (execution_owner_instance_id) REFERENCES java_instance(instance_id)`
- `CHECK(status IN ('RUNNING','SUCCEEDED','FAILED'))`
- 인덱스: `idx_stage_run_version(stage_version_id)`
- 인덱스: `idx_stage_run_workspace(workspace_id)`
- 인덱스: `idx_stage_run_execution_owner(status, execution_owner_instance_id)`

V52는 기존 실행에 NULL을 허용합니다. 신규 실행은 소유 JVM을 기록하며 GPU 스테이지 복구는 이전 JVM의 종료 확인 후 소유권을 변경합니다.

공통 감사 정보는 [공통 규칙](../../schema-rules.md)을 따릅니다. 실행 요청자·작업자는 서버가 확인한 user_key입니다. 공개 스테이지·프로세서 버전과 실제 아티팩트를 참조하고 부모 삭제에 연쇄 삭제하지 않습니다. 소속과 바인딩 대응은 실행 서비스가 검사합니다.

V57의 `execution_mode`는 VARCHAR(10) NOT NULL입니다. 단독 실행은 접수 시 NATIVE 또는 DOCKER를 저장하고 파이프라인의 스테이지에는 상위 실행 모드를 복사합니다. 기존 행은 NATIVE입니다.
