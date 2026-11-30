# 프로세서·스테이지 테이블 정의

- 상태: 구현. V33, app 데이터소스, H2 통합 테스트 및 local DB 적용
- 기준일: 2026-11-30
- 구조: 프로세서 → 스테이지 → 파이프라인. 이번 구현은 앞의 두 계층 11개 테이블이며 상위 파이프라인은 미구현입니다.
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
