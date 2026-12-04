# ADR-058: 공개 스테이지로 구성하는 파이프라인 정의 저장

- 상태: 채택·구현
- 날짜: 2026-11-30
- 관련 기록: [ADR-057](ADR-057-stage-flow-persistence.md), [3계층 저장 설계](../plans/backend/pipeline-flow-persistence-design.md)

## 맥락

프로세서 → 스테이지 → 파이프라인 명명과 스키마 설계에 따라 스테이지 편집기를 구현한 뒤, 사용자가 상위 파이프라인 구현을 지시했습니다. 스테이지 내부 프로세서를 직접 연결하지 않고 스테이지의 외부 입출력만 연결해야 합니다.

## 대안

- 스테이지 그래프를 복사해 상위 정의에 평탄화: 참조 의미와 독립 버전 관리가 흐려집니다.
- 공개 스테이지 버전 참조: 내부 구성을 숨기고 동일 버전을 여러 노드에서 재사용할 수 있습니다.

## 결정

V34의 pipeline 계열 7개 테이블에 정의를 저장합니다. pipeline_stage_node는 같은 공간의 PUBLISHED stage_version을 고정 참조하며 stage_input·stage_output에 연결합니다. 새 스테이지 버전을 공개해도 기존 참조를 치환하지 않습니다. 내부 프로세서 파라미터 덮어쓰기는 지원하지 않습니다.

React Flow의 `/pipelines` 독립 페이지를 제공합니다. 작성본 저장·공개·복사·revision·권한 규칙은 스테이지와 같은 원칙이며 파이프라인 도메인에 명시적으로 구현합니다. 공통 실행 프레임워크나 재귀 그룹 구조는 추가하지 않습니다. 외부 입력의 필수 여부는 해당 stage_input이 바인딩한 processor_input 중 하나라도 필수인지로 계산합니다.

## 결과

스테이지 반복 배치와 외부 입력·최종 출력 노출, 표시 좌표와 버전 고정이 가능합니다. 기능 권한은 pipeline:definition:read/create/update/publish이고 local 관리자에게만 자동 부여합니다. pipeline_output은 중간 스테이지 출력도 노출할 수 있습니다. 실제 실행·아티팩트 바인딩·파이썬 워커는 이번 범위에 없습니다. 검증은 [구현 결과](../plans/backend/pipeline-flow-persistence-design.md#파이프라인-구현-결과--2026-11-30)를 따릅니다.
