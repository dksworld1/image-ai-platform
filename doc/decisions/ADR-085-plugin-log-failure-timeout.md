# ADR-085: 로그 저장 실패와 실행 기한의 이중 감시

- 상태: 로그 실패 정책 채택·미구현. 시간 제한 정책은 ADR-086을 거쳐 [ADR-091](ADR-091-java-execution-timeout.md)로 대체
- 날짜: 2026-12-23
- 관련 기록: [ADR-081](ADR-081-python-execution-lifetime.md), [ADR-084](ADR-084-supervisor-log-rotation.md)

## 맥락

로그 저장은 모듈 실행의 일부입니다. 저장 오류가 발생하거나 쓰기가 멈추면 Runner가 결과를 만들었더라도 실행이 정상 완료됐다고 볼 수 없습니다.

## 대안

로그를 버리며 계속 실행하면 불완전한 기록을 성공으로 처리할 수 있습니다. 한 주체만 시간을 감시하면 해당 주체가 정지했을 때 실행 기한을 집행하기 어렵습니다.

## 결정

로그 저장 오류는 실행 실패로 처리합니다. Supervisor와 Java 스케줄러는 로그 마무리까지 포함한 동일한 실행 기한을 독립적으로 감시합니다. Supervisor가 현장에서 종료를 집행하고 Java 스케줄러가 미처리 종료를 보완해 DB 상태를 최종 확정합니다.

## 결과

최초 JVM이 사라져도 Supervisor가 기한을 지킵니다. 반대로 Supervisor가 멈추면 Java가 독립적으로 해당 실행 그룹을 제어할 수 있어야 합니다. [로그 오류 처리](../plans/backend/python-plugin-stage-design.md#로그-오류와-시간-초과)와 [실행 기한](../plans/backend/gpu-lease-design.md#jvm-종료와-실행-시간-제한)에 판정 기준을 기록합니다.
