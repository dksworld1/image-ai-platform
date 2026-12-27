# ADR-121: 네이티브와 Docker 실행기 분리

- 상태: 채택 · V57 구현
- 날짜: 2026-12-27
- 관련 기록: ADR-115, ADR-116, ADR-119, ADR-120

## 맥락

CPU·GPU 선택과 플러그인 실행환경 선택은 독립적이다. JVM 재기동 후에도 기존 실행을 올바른 방식으로 감시해야 한다.

## 대안

- 서비스마다 실행 방식 분기를 추가하면 실행과 복구의 상태 해석이 달라질 수 있다.
- 실행 서비스 전체를 복제하면 임대 및 결과 확정 절차를 중복 관리해야 한다.

## 결정

PluginExecutionRuntime 아래에 NativeExecutionRuntime과 DockerExecutionRuntime을 둔다. ExecutionRuntimeSelector가 신규 실행은 설정으로, 복구는 저장된 시도 정보로 선택한다. DockerClient는 초기에는 CLI를 사용한다. 생성과 시작을 분리해 서비스가 두 호출 사이에 컨테이너 ID 저장을 확정한다.

## 결과

임대, 실행 승인, 시작권 회수와 결과 확정은 공통으로 관리한다. CPU는 임대 없이 실행한다. [실행 계약과 구현 전 검토](../plans/backend/docker-plugin-runtime.md)에 상세 설계와 미결 사항을 기록한다.
