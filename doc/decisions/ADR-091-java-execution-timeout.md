# ADR-091: Java 실행기와 스케줄러의 단일 실행 기한

- 상태: 채택·단일 설정 적용, 복구 스케줄러 미구현
- 날짜: 2026-12-24
- 관련 기록: [ADR-085](ADR-085-plugin-log-failure-timeout.md)의 감시 주체와 [ADR-086](ADR-086-execution-deadlines.md)의 두 기한을 대체하고 [ADR-090](ADR-090-missing-exit-record.md)의 예외를 명시합니다.

## 맥락

Java 실행기와 같은 호스트의 복구 스케줄러가 실행 종료와 GPU 반납을 함께 처리합니다.

## 대안

Supervisor와 Java에 서로 다른 기한을 두면 JVM 중단 중에도 종료할 수 있지만 기한별 판정과 종료 권한을 조율해야 합니다.

## 결정

Java 실행기와 Java 스케줄러가 타임아웃을 전담합니다. 최초 실행 시작 시각에 Spring의 `app.stage-execution.timeout`을 더한 절대 기한을 공유합니다. Supervisor는 Runner 실행과 로그 수집 및 종료 기록을 담당하며 타임아웃을 집행하지 않습니다.

## 결과

Java 중단 동안 집행이 지연될 수 있습니다. Java가 시간 초과 종료 의사를 DB에 기록하고 대상 그룹의 종료를 확인한 경우에는 Supervisor의 종료 기록이 누락돼도 시간 초과로 확정합니다. [실행 기한과 복구 절차](../plans/backend/gpu-lease-design.md#jvm-종료와-실행-시간-제한)를 따릅니다.
