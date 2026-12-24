# ADR-090: Supervisor 종료 기록 최종 미생성 시 실행 실패

- 상태: 채택·미구현. Java의 시간 초과 종료 예외는 [ADR-091](ADR-091-java-execution-timeout.md)을 따릅니다.
- 날짜: 2026-12-24
- 관련 기록: [ADR-085](ADR-085-plugin-log-failure-timeout.md), [ADR-086](ADR-086-execution-deadlines.md)

## 맥락

Runner가 결과를 게시한 뒤 Supervisor가 로그를 마무리하기 전에 중단될 수 있습니다.

## 대안

출력 파일만으로 성공을 인정하면 필수 로그 저장 실패를 놓칠 수 있습니다.

## 결정

시작된 실행의 `exit.json` 최종 미생성이 확인되면 `FAILED`로 처리합니다. 실행 중이거나 저장소에 접근할 수 없으면 판정을 보류합니다.

## 결과

유효한 결과 파일이 있어도 종료 기록 누락을 성공으로 처리하지 않습니다. GPU 반납은 별도로 종료와 자원 정리를 확인합니다. [복구 판정 기준](../plans/backend/gpu-lease-design.md#스케줄러의-미회신-작업-완료-처리)을 따릅니다.
