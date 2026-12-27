# ADR-125: 실행 승인 판정과 종료·정리 복구

- 상태: 2항은 [ADR-126](ADR-126-running-termination.md)으로 대체
- 날짜: 2026-12-27
- 관련 기록: ADR-119, ADR-122, ADR-123, ADR-124

## 맥락

Docker에서는 실행 승인 전에 이름과 컨테이너 ID가 존재할 수 있다. 종료 요청 직후 JVM이 중단되거나 부재 판정 후 컨테이너가 발견되는 경우에도 추적을 이어가야 한다.

## 대안

이름만으로 승인 여부를 판단하면 미승인 시도를 놓친다. RUNNING 임대만 조회하면 별도 커밋된 CLEANING에서 종료 처리가 중단된다.

## 결정

1. Docker는 상태와 승인 시각으로 미실행을 판정한다.
2. GPU 종료 요청과 CLEANING을 함께 기록하고 복구한다. 기존 네이티브 RUNNING 종료 요청도 지원한다.
3. Docker 데몬 ID를 생성 전에 고정하고 조회 및 제어 시 검증한다.
4. 부재 확정 후 동일 대상이 재발견되면 이전 부재 판정을 보존하고 정리만 재개한다.
5. paused, restarting, removing, dead는 상태별로 처리하고 종료 증거를 별도로 확인한다.

## 결과

[GPU 임대 설계](../plans/backend/gpu-lease-design.md)와 [Docker 복구 정책](../plans/backend/docker-plugin-runtime.md)에 상태 전이와 검증 범위를 기록한다. 현행 네이티브 구현은 아직 CLEANING을 기록하지 않는다.
