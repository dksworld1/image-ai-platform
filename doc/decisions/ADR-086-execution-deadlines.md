# ADR-086: Supervisor와 Java 스케줄러의 실행 기한 분리

- 상태: [ADR-091](ADR-091-java-execution-timeout.md)로 대체. 두 기한 설정 폐기
- 날짜: 2026-12-23
- 관련 기록: [ADR-085](ADR-085-plugin-log-failure-timeout.md)의 동일 기한 정책 대체

## 맥락

Supervisor가 로그를 닫고 프로세스 그룹을 정리하는 동안 스케줄러가 동시에 강제 종료하면 종료 증거를 잃을 수 있습니다.

## 대안

같은 기한은 종료 처리가 겹치기 쉽습니다. 두 기한을 분리하면 Supervisor가 먼저 정리할 수 있습니다.

## 결정

Spring의 `app.stage-execution.timeout`과 `scheduler-timeout`을 최초 시작 시각에 각각 더합니다. 스케줄러 제한 시간은 반드시 더 길게 지정합니다. 정상 종료 시 Java 실행기와 스케줄러 모두 반납할 수 있으며 두 경로가 같은 임대를 한 번만 반납합니다.

## 결과

스케줄러의 최종 기한은 종료 집행 기준입니다. 이미 끝난 작업의 결과 처리와 반납은 즉시 가능합니다. [상세 설계](../plans/backend/gpu-lease-design.md#jvm-종료와-실행-시간-제한)를 따릅니다.
