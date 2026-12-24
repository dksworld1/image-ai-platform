# `gpu_device` 테이블 정의

- 종류 · app 데이터소스 테이블 정의
- 구현 · V48 스키마
- 기준일 · 2026-12-24

GPU UUID당 한 행을 저장합니다. 장치 행은 [GPU 승인 설계](../../../plans/backend/gpu-lease-design.md#b-gpu별-단일-임대-승인)의 장치별 잠금에 사용합니다. 임대 이력은 [gpu_lease](gpu-lease.md)를 참조합니다.

| 컬럼 | 형식 | NULL | 기본값 | 의미 |
|---|---|---|---|---|
| `gpu_uuid` | `VARCHAR(100)` | 불가 | 없음 | GPU 장치 UUID·PK |
| `gpu_name` | `VARCHAR(255)` | 불가 | 없음 | 장치 이름 |
| `total_mib` | `BIGINT` | 불가 | 없음 | 장치 총 메모리(MiB). `CHECK (total_mib > 0)` |
| `status` | `VARCHAR(20)` | 불가 | 없음 | 장치 상태. `ACTIVE`, `INACTIVE`만 허용 |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` | 생성 시각 |
| `updated_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` | 수정 시각 |
| `created_by` | `VARCHAR(100)` | 불가 | `'0'` | 생성 작업자 |
| `updated_by` | `VARCHAR(100)` | 불가 | `'0'` | 수정 작업자 |

공통 감사 정보는 [공통 규칙](../../schema-rules.md)을 따릅니다.
