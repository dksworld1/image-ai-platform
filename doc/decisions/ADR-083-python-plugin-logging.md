# ADR-083: Python 플러그인 로그 레벨과 파일 경로 관리

- 상태: 채택·미구현. 파일 직접 연결 방식은 [ADR-084](ADR-084-supervisor-log-rotation.md)로 대체
- 날짜: 2026-12-23
- 관련 기록: [ADR-062](ADR-062-common-python-plugin-runner.md), [ADR-081](ADR-081-python-execution-lifetime.md)

## 맥락

실행마다 Java가 로그 레벨을 지정하고, JVM 종료 후에도 플러그인의 표준 출력과 오류를 기록할 수 있어야 합니다.

## 대안

플러그인마다 파일 핸들러를 구성하면 초기화가 중복되고 일반 `print()` 출력은 따로 처리해야 합니다. 감독기가 표준 스트림을 파일로 연결하면 플러그인에서 경로를 관리할 필요가 없습니다.

## 결정

Java는 실행 요청에 로그 레벨을 담습니다. 감독기는 시도별 로그 파일 경로를 결정하고 Runner를 시작할 때 표준 출력과 오류에 각각 파일을 연결합니다. Runner는 플러그인을 import하기 전에 전달받은 레벨로 Python 로깅을 공통 초기화합니다.

## 결과

CPU와 GPU 작업에 같은 규칙을 적용합니다. 로그 레벨은 Python 로깅에 적용하며 표준 스트림에 직접 쓰는 출력은 그대로 기록합니다. [실행 계약과 검증 계획](../plans/backend/python-plugin-stage-design.md#플러그인-로그-처리)을 따릅니다.
