# ADR-094: GPU 보유 서버 재기동 시 미시작 예약 복구

- 상태: 채택·미구현. STARTING 제외 조건은 [ADR-097](ADR-097-starting-recovery.md)로 대체
- 날짜: 2026-12-24
- 관련 기록: [ADR-087](ADR-087-lease-start-lock.md), [ADR-089](ADR-089-local-execution-recovery.md)

## 맥락

예약 커밋 직후 JVM이 종료되면 Python이 시작되지 않았는데도 프로세서가 실행 중으로 남습니다.

## 대안

예약 만료까지 기다리면 복구가 지연됩니다. 로컬 GPU의 모든 예약을 초기화하면 함께 실행 중인 다른 JVM의 예약까지 회수됩니다.

## 결정

GPU 보유 서버의 Java가 기동할 때 종료된 이전 JVM의 RESERVED 임대를 반납하고 기존 processor_run을 WAITING으로 복귀시킵니다. 시작 권한을 얻은 STARTING 이후에는 적용하지 않습니다. [복구 조건과 트랜잭션](../plans/backend/gpu-lease-design.md#미시작-임대-기동-복구)을 따릅니다.

## 결과

파이프라인과 스테이지 실행 ID를 유지합니다. 미시작 이력은 보존하고 재할당 시 새 시도를 생성합니다. 실행된 플러그인의 실패는 자동 재시도하지 않습니다.
