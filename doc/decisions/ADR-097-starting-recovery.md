# ADR-097: Java 기동 시 준비 중이던 GPU 작업의 대기 복귀

- 상태: 채택·미구현
- 날짜: 2026-12-24
- 대체 범위: ADR-094·095의 STARTING 복구 제외 조건
- 관련 기록: [ADR-096](ADR-096-running-before-launch.md)

## 맥락

STARTING은 입력과 작업 경로를 준비하는 단계입니다. 실행 그룹 ID와 RUNNING을 함께 커밋해야 Supervisor를 시작할 수 있습니다.

## 대안

준비 도중 JVM이 종료됐을 때 작업 전체를 실패 처리하면 Python이 실행되기 전에도 사용자가 작업을 다시 요청해야 합니다.

## 결정

Java 기동 시 한 번 수행하는 [미시작 임대 복구](../plans/backend/gpu-lease-design.md#미시작-임대-기동-복구)에 RESERVED와 STARTING을 모두 포함합니다. 이전 JVM 종료를 확인하고 잠금 아래 상태를 재검증한 후 임대 반납, 기존 시도 실패 처리, 동일 프로세서의 WAITING 복귀와 새 JVM 지정을 함께 커밋합니다.

## 결과

새 시도는 별도 작업 경로에서 준비를 다시 시작합니다. RUNNING이 먼저 커밋됐다면 PID가 없어도 대기 상태로 되돌리지 않고 기존 그룹을 조사합니다.
