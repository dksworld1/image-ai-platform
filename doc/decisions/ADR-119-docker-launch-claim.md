# ADR-119: Docker와 네이티브의 파일 기반 시작권 통일

- 상태: 채택 · Docker 미구현
- 날짜: 2026-12-27
- 대체/관련 기록: [ADR-115 일부 대체](ADR-115-docker-execution-group.md), [ADR-099](ADR-099-gpu-transition-locks.md)

## 맥락

Java가 시작 요청을 보낸 뒤 종료되면 DB 잠금이 풀려도 Docker 데몬이 요청을 처리할 수 있다.

## 대안

임대 행을 다시 잠그고 Docker 응답까지 기다리면 정상 경합은 줄지만 데몬 지연 동안 종료 처리도 대기하며 요청 유실 여부는 여전히 확인해야 한다.

## 결정

실행 승인과 종료·반납 상태 전이에는 기존 잠금을 유지한다. `docker start` 직전 임대 행을 다시 잠그지 않는다. Supervisor와 Java가 시도별로 하나뿐인 `launch.ready`를 같은 디렉터리에서 원자적으로 변경해 Runner 실행 여부를 결정한다.

## 결과

시작권을 회수한 뒤 늦게 실행된 컨테이너는 Runner를 시작할 수 없다. DB 종료 요청과 파일 회수 사이에 Supervisor가 먼저 획득할 수 있으므로 종료 처리는 획득 결과와 실제 실행 상태를 함께 확인한다. [설계서](../plans/backend/docker-plugin-runtime.md#실행-승인과-파일-기반-시작권)의 마운트 조건과 장애 검증을 적용한다.
