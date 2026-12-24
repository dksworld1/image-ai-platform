# `gpu_lease` 테이블 정의

- 종류 · app 데이터소스 테이블 정의
- 구현 · V48 스키마
- 기준일 · 2026-12-24

GPU 예약과 반납을 프로세서 시도별로 기록합니다. 장치와 함께 실행 호스트와 소유 JVM을 추적합니다. 상태 전이와 반납 기준은 [GPU 임대·실행 복구 설계](../../../plans/backend/gpu-lease-design.md#상태-전이-규칙)를 참조합니다.

| 컬럼 | 형식 | NULL | 기본값 | 의미 |
|---|---|---|---|---|
| `lease_id` | `VARCHAR(36)` | 불가 | 없음 | 임대 UUID·PK |
| `host_id` | `VARCHAR(255)` | 불가 | 없음 | GPU를 임대한 실행 호스트 |
| `gpu_uuid` | `VARCHAR(100)` | 불가 | 없음 | [GPU 장치](gpu-device.md) FK |
| `attempt_id` | `VARCHAR(36)` | 불가 | 없음 | [프로세서 시도](processor-attempt.md) FK·UNIQUE |
| `owner_instance_id` | `VARCHAR(36)` | 불가 | 없음 | [소유 JVM](java-instance.md) FK |
| `reserved_mib` | `BIGINT` | 불가 | 없음 | 예약한 메모리(MiB). `CHECK (reserved_mib > 0)` |
| `state` | `VARCHAR(20)` | 불가 | 없음 | `RESERVED`, `STARTING`, `RUNNING`, `CLEANING`, `RELEASED`만 허용 |
| `row_version` | `BIGINT` | 불가 | `0` | 행 갱신 버전. `CHECK (row_version >= 0)` |
| `starting_at` | `TIMESTAMP WITH TIME ZONE` | 허용 | 없음 | `STARTING` 전환 시각 |
| `reservation_deadline_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | 없음 | 예약 기한 |
| `preparation_deadline_at` | `TIMESTAMP WITH TIME ZONE` | 허용 | 없음 | 준비 기한 |
| `released_at` | `TIMESTAMP WITH TIME ZONE` | 허용 | 없음 | 반납 시각 |
| `reason` | `VARCHAR(2000)` | 허용 | 없음 | 상태 전이 사유 |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` | 생성 시각 |
| `updated_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` | 수정 시각 |
| `created_by` | `VARCHAR(100)` | 불가 | `'0'` | 생성 작업자 |
| `updated_by` | `VARCHAR(100)` | 불가 | `'0'` | 수정 작업자 |

`ck_gpu_lease_release`는 `RELEASED` 상태에서만 반납 시각을 필수로 기록하게 합니다. `idx_gpu_lease_device_release(gpu_uuid, released_at)`와 `idx_gpu_lease_owner_release(owner_instance_id, released_at)`는 장치·소유 JVM별 미반납 조회에 사용합니다.

시도별 임대는 최대 한 건입니다. 같은 장치의 임대는 시도별로 저장하고 초기 단일 임대 한도는 [승인 정책](../../../decisions/ADR-102-exclusive-gpu-lease.md)을 따릅니다. 공통 감사 정보는 [공통 규칙](../../schema-rules.md)을 따릅니다.
