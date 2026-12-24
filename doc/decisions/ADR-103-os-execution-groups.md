# ADR-103: Linux 독립 서비스와 Windows 로컬 실행 그룹

- 상태: 채택·미구현
- 날짜: 2026-12-24
- 관련 기록: [ADR-081](ADR-081-python-execution-lifetime.md), [ADR-089](ADR-089-local-execution-recovery.md), [ADR-096](ADR-096-running-before-launch.md)

## 맥락

운영 Linux에서 Java 서비스 재시작은 진행 중인 Python에 영향을 주면 안 됩니다. 기한 초과 시 Java는 시도별 자식까지 종료하고 실제 종료를 확인해야 합니다. Windows는 로컬에서 그룹별 PID 조회만 필요합니다.

## 대안

Java가 수집한 자손 PID 목록은 조회 후의 새 자식을 놓칠 수 있습니다. 세션 분리만으로는 Java 서비스의 종료 범위에서 분리됐다고 판단할 수 없습니다.

## 결정

Linux는 전용 계정의 systemd 사용자 관리자에 시도별 transient service를 만들고 cgroup v2로 추적합니다. Windows는 동일 세션의 이름 있는 Job Object로 멤버 PID만 조회합니다. [OS 실행 그룹](../plans/backend/gpu-lease-design.md#os-실행-그룹)에 시작·조회·정리 절차를 둡니다.

## 결과

Linux에서 Java와 Python을 별도 서비스로 운영합니다. 실행 기한은 Java가 집행하고 systemd는 종료 요청 후 잔여 프로세스 정리를 담당합니다. Windows에는 그룹 일괄 종료를 구현하지 않습니다. [운영 전제](../operations/deployment.md#linux-gpu-실행-그룹-도입-계획)를 충족해야 하며 실제 OS 검증은 구현 단계에 진행합니다.
