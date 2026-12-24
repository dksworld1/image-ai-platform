# 프로세서·스테이지 테이블 정의

- 상태: app 데이터소스에 정의·실행 이력·GPU 임대 구조 구현
- 기준일: 2026-12-24
- 구조: V33 정의 11개, V35 실행 7개, V48 JVM·장치·임대 3개 테이블입니다.
- [설계와 저장 정책](../../../plans/backend/pipeline-flow-persistence-design.md), [공통 감사 규칙](../../schema-rules.md)

| 테이블 | 목적 |
|---|---|
| [processor](processor.md) | 재사용 프로세서 |
| [processor_version](processor-version.md) | 프로세서 버전과 플러그인 고정 설정 |
| [processor_input](processor-input.md) | 프로세서 입력 포트 |
| [processor_output](processor-output.md) | 프로세서 출력 포트 |
| [stage](stage.md) | 스테이지 관리 정보 |
| [stage_version](stage-version.md) | 스테이지 정의 버전·뷰포트·저장 충돌 번호 |
| [stage_processor_node](stage-processor-node.md) | 스테이지 내부 프로세서 배치 |
| [stage_input](stage-input.md) | 스테이지 외부 입력 |
| [stage_processor_edge](stage-processor-edge.md) | 프로세서 출력에서 입력으로 이어지는 연결 |
| [stage_input_binding](stage-input-binding.md) | 스테이지 입력에서 내부 프로세서로 전달하는 연결 |
| [stage_output](stage-output.md) | 내부 프로세서 출력을 외부에 노출하는 이름 |

constraints_json은 후속 포트 제약 계약을 위한 선택 컬럼이며 현재 편집 API는 이를 수정하거나 실제 파일 형식을 검사하지 않습니다. processor 카탈로그는 공개 버전 읽기만 제공하며 등록 UI·실행기는 후속 범위입니다. local 예시 카탈로그는 local 전용 seed에만 있습니다.

## 실행 테이블 — V35

실행 API·내부 엔진을 구현하고 테스트·local DB에 적용했습니다. 운영 미적용입니다. 정의와 실제 실행은 별도 엔티티이며 [실행 계약](../../../plans/backend/python-plugin-stage-design.md#실행-엔진-구현--2026-12-01)을 따릅니다.

| 테이블 | 목적 |
|---|---|
| [stage_run](stage-run.md) | 고정 스테이지 버전의 실행 요청·상태·오류·요청자 |
| [processor_run](processor-run.md) | 배치 노드별 실행 상태와 실제 합성 매개변수 |
| [processor_attempt](processor-attempt.md) | 파이썬 실행 시도·종료 코드·제한된 로그 |
| [stage_run_input](stage-run-input.md) | 실제 외부 입력 아티팩트와 원본 데이터셋 버전 |
| [processor_attempt_input](processor-attempt-input.md) | 실행 시도에 사용한 포트별 아티팩트 |
| [processor_attempt_output](processor-attempt-output.md) | 성공 시도에서 함께 확정한 포트별 출력 아티팩트 |
| [stage_run_output](stage-run-output.md) | 스테이지 전체 성공 시 노출하는 최종 출력 |

## 매니페스트 식별자 — V36

processor.family_id와 processor_version.module_id/module_version을 추가했습니다. 기존 UUID·version_no·실행 환경은 유지합니다. 새 등록은 버전마다 새 모듈 ID를 요구하며 실제 DB 실행 선택은 runtime_ref를 따릅니다. [등록 계약](../../../plans/backend/python-plugin-stage-design.md#모듈-매니페스트-등록--2026-12-04)을 참조합니다.

## GPU 임대와 실행 이력 — V48·V49·V51

[V51](../../../../backend/src/main/resources/db/migration/app/V51__add_gpu_clock.sql)은 DB에서 `java.time.Instant.now`를 실행하는 H2 함수 `gpu_clock()`을 추가합니다. 상태 전이에서는 행 잠금을 획득한 후 이 값을 마이크로초 정밀도로 읽고 기한 비교와 감사 시각에 함께 사용합니다.

2026-12-24 기준 app 데이터소스의 [V48](../../../../backend/src/main/resources/db/migration/app/V48__create_gpu_leases.sql)은 JVM 등록과 장치·임대를 추가하고 [processor_version](processor-version.md)에 GPU 필요 여부를 저장합니다. [V49](../../../../backend/src/main/resources/db/migration/app/V49__extend_processor_executions.sql)는 [processor_run](processor-run.md)과 [processor_attempt](processor-attempt.md)에 대기·준비·실행 이력과 `FINALIZING`을 추가합니다. GPU 승인·실행·복구의 구현 및 DB 검증 상태는 [단계별 작업 이력](../../../plans/gpu-execution-implementation-plan.md#작업-이력)을 참조합니다.

| 테이블 | 목적 |
|---|---|
| [java_instance](java-instance.md) | JVM 기동별 호스트와 OS 프로세스 식별 정보 |
| [gpu_device](gpu-device.md) | GPU UUID별 장치 정보와 임대 승인 시 잠금 대상 |
| [gpu_lease](gpu-lease.md) | 프로세서 시도별 GPU 예약·반납과 소유 JVM 이력 |
