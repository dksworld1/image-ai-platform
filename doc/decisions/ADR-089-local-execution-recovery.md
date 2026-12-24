# ADR-089: 동일 호스트에서 Python 실행 복구

- 상태: 채택·미구현
- 날짜: 2026-12-24
- 관련 기록: [ADR-081](ADR-081-python-execution-lifetime.md), [ADR-086](ADR-086-execution-deadlines.md)

## 맥락

운영 Linux에서는 서비스 관리자가 장애 발생 후 Java를 같은 호스트에서 자동 재기동한다고 전제합니다. Windows는 개발 환경입니다.

## 대안

다른 서버에서 종료를 집행하려면 별도 호스트 서비스와 제어 경로가 필요합니다.

## 결정

원격 종료와 Host Agent 도입은 제외합니다. 원래 호스트의 Java 스케줄러가 재기동 후에도 [실행 복구](../plans/backend/gpu-lease-design.md#e-동일-호스트에서의-실행-복구)를 담당합니다.

## 결과

Java와 Supervisor가 동시에 멈추면 최종 종료 집행은 Java 복구까지 지연될 수 있습니다. 종료가 확인될 때까지 GPU 예약을 유지합니다.
