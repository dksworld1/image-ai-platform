# 설계 제안: 프로세서·스테이지·파이프라인 정의의 관계형 저장

- 종류: 설계 제안
- 승인 상태: 2026-11-30 사용자 지시로 스테이지 생성·프로세서 배치·저장 프런트/백엔드 구현 승인
- 구현 상태: 프로세서 카탈로그·스테이지·파이프라인 정의와 동기 스테이지 실행 구현. 상위 파이프라인 실행은 후속
- 작성일: 2026-11-29
- 갱신일: 2026-11-30
- 관련 문서: [실행 파이프라인 모델링](../execution-pipeline-data-modeling.md), [파이썬 플러그인 프로세서](python-plugin-stage-design.md), [데이터셋 입력 검토](dataset-version-design.md), [공통 스키마 규칙](../../db-schema/schema-rules.md)

## 문제와 목표

사용자가 스테이지 캔버스에 프로세서를 배치하고 포트를 연결한 뒤 저장하면, 프런트는 구조화된 JSON을 보내고 서버는 이를 해석하여 관계형 DB에 저장합니다. 조회한 정의로 노드·연결·설정·배치를 복원할 수 있어야 합니다.

여기서 스키마 변환은 요청마다 CREATE TABLE을 수행하는 의미가 아닙니다. 미리 정의한 고정 테이블에 JSON의 각 구성 요소를 행으로 매핑합니다. 플로우 전체 JSON 하나만 저장하는 방식은 사용하지 않습니다.

## 범위와 제외 범위

- 우선 구현 제안: 프로세서 버전·포트 조회 기반 편집, 스테이지 생성, 작성본 저장·조회, 정의 버전 공개와 새 작성본 생성.
- 승인된 구현 범위: 프로세서 카탈로그 조회, 스테이지 정의 테이블·API·React Flow 편집기. 상위 파이프라인 저장은 후속 범위입니다.
- 제외: 파이썬 실행기, 실행 상태·큐·로그, 실행 이력·재시도·계보 테이블, 반복·조건 분기·서브플로우, 실시간 공동 편집.
- 프런트 캔버스 라이브러리는 React Flow를 후보로 둡니다. 서버 계약은 라이브러리의 내부 객체와 분리합니다.

## 제안 설계

### 계층과 명명 결정 — 2026-11-29

```text
파이프라인: 스테이지들을 연결한 전체 흐름
  └─ 스테이지: 프로세서들을 연결한 재사용 처리 흐름
       └─ 프로세서: 파이썬 플러그인으로 수행하는 개별 처리 기능
```

프로세스 그룹이라는 별도 엔티티는 두지 않고 스테이지로 통일합니다. 스테이지 안에는 프로세서만, 파이프라인 안에는 스테이지만 배치합니다. 재귀적인 스테이지 중첩과 파이프라인에 프로세서 직접 배치는 초기 범위에 포함하지 않습니다.

기존 초안의 stage 계열(원자 처리)은 processor 계열로, pipeline 계열(프로세서 흐름)은 stage 계열로 재정의했습니다. pipeline 계열은 상위 스테이지 흐름에 새로 정의합니다. 아래 이름은 신규 스키마 후보이며 실제 테이블 이름을 변경하는 migration을 수행한 것이 아닙니다.


### 1. 핵심 구분

- 프로세서: 재사용 가능한 처리 기능. 공개한 특정 버전에 실행 설정·입출력 포트를 고정합니다.
- 노드: 프로세서 버전 한 개를 캔버스에 배치한 인스턴스. 같은 버전을 여러 노드로 배치할 수 있습니다.
- 연결: 출발 노드의 출력 포트에서 도착 노드의 입력 포트로 전달한다는 정의. 아티팩트 실체를 저장하는 행이 아닙니다.
- 스테이지 입력: 실행 시 외부에서 받을 이름 있는 입력. 화면에는 입력 노드로 표시할 수 있지만 프로세서 실행 노드로 저장하지 않습니다.
- 스테이지 출력: 외부에 노출할 노드 출력 포트의 이름. 같은 노드 출력은 여러 후속 노드에 전달할 수 있습니다.

포트 하나는 아티팩트 하나를 전달하며, 아티팩트 하나는 여러 파일을 포함합니다. 여러 입력은 이름 있는 포트를 여러 개 선언해 표현합니다. **입력 포트 개수는 프로세서 버전마다 다를 수 있지만, 같은 버전의 포트 목록은 고정**합니다. 한 포트에 가변 개수 아티팩트를 연결하는 기능은 기존 설계와 다르므로 이번 안에는 포함하지 않습니다. 아티팩트셋은 다시 도입하지 않습니다.

### 2. 관계 모델

```mermaid
erDiagram
    processor ||--o{ processor_version : versions
    processor_version ||--o{ processor_input : inputs
    processor_version ||--o{ processor_output : outputs
    processor_version ||--o{ stage_processor_node : used_by
    stage ||--o{ stage_version : versions
    stage_version ||--o{ stage_processor_node : nodes
    stage_version ||--o{ stage_processor_edge : edges
    stage_version ||--o{ stage_input : inputs
    stage_input ||--o{ stage_input_binding : feeds
    stage_version ||--o{ stage_output : exposes
    pipeline ||--o{ pipeline_version : versions
    pipeline_version ||--o{ pipeline_stage_node : nodes
    stage_version ||--o{ pipeline_stage_node : reused_by
    pipeline_version ||--o{ pipeline_stage_edge : edges
    pipeline_version ||--o{ pipeline_input : inputs
    pipeline_input ||--o{ pipeline_input_binding : feeds
    pipeline_version ||--o{ pipeline_output : exposes
```

전체는 18개 테이블 후보입니다. 프로세서 카탈로그 4개, 스테이지 정의 7개, 상위 파이프라인 정의 7개로 나눕니다. 우선 스테이지 편집·저장에 필요한 11개를 구현 대상으로 제안하며 상위 7개는 후속 구현 범위입니다. 기존 논리 모델의 입력·출력 분리를 유지합니다. 실행 테이블은 만들지 않습니다.

### 3. 공통 물리 규칙

- 데이터소스: `app`. 신규 엔티티 PK는 서버 UUID `VARCHAR(36)`입니다.
- 모든 테이블에 `created_at`, `updated_at`(TIMESTAMP WITH TIME ZONE NOT NULL), `created_by`, `updated_by`(VARCHAR(100) NOT NULL)를 둡니다. 서버가 확인한 내부 user_key를 기록하며 상세는 공통 규칙을 따릅니다.
- 아래 `?`는 NULL 허용, 그 외 컬럼은 NOT NULL입니다. PK·FK·소속 컬럼은 일반 컬럼과 별도로 자동 생성하지 않고 명시합니다.
- `name`은 VARCHAR(200), `description`은 VARCHAR(2000), 포트 이름과 클라이언트 키는 VARCHAR(100). 포트 이름은 버전 안에서 변경 가능한 표시 문구와 구분되는 계약 이름입니다.
- JSON 설정은 초기 호환성을 위해 유효한 JSON 객체를 담은 CLOB으로 제안합니다. 노드·포트·연결 FK는 JSON에 숨기지 않습니다. Java DTO/record는 Integer·Long·Boolean·BigDecimal 등 래퍼 타입을 사용합니다.

### 4. 프로세서 카탈로그 — 4개

| 테이블 | 업무 컬럼 후보 | 키·주요 제약 |
|---|---|---|
| `processor` | processor_id, workspace_id(FK), name, description? | PK processor_id, 같은 공간 내 동일 이름 허용 |
| `processor_version` | processor_version_id, processor_id(FK), version_no INTEGER, status VARCHAR(20), execution_type VARCHAR(30), code_ref VARCHAR(500), entry_point VARCHAR(500), runtime_ref VARCHAR(200), contract_version VARCHAR(30), parameter_defaults_json CLOB | PK processor_version_id, UNIQUE(processor_id, version_no), version_no > 0, status=DRAFT/PUBLISHED, execution_type=PYTHON_SCRIPT |
| `processor_input` | processor_input_id, processor_version_id(FK), port_name VARCHAR(100), description?, required BOOLEAN, constraints_json CLOB? | PK processor_input_id, UNIQUE(processor_version_id, port_name) |
| `processor_output` | processor_output_id, processor_version_id(FK), port_name VARCHAR(100), description?, constraints_json CLOB? | PK processor_output_id, UNIQUE(processor_version_id, port_name) |

code_ref는 운영자가 등록한 고정 스크립트 배포물 식별값이며 entry_point는 그 안의 상대 경로입니다. 클라이언트가 임의 스크립트 경로나 실행 명령을 노드에 지정하지 않습니다. 선택 제약은 기존 프로세서 제안대로 필요한 처리기에만 선언합니다.

공개한 프로세서 버전·포트는 불변이며 노드는 PUBLISHED 버전만 선택합니다. 카탈로그 등록 UI와 스크립트 배포는 후속 작업으로 두고, 첫 플로우 구현에 필요한 카탈로그 데이터 준비 방식은 승인 후 정합니다.

### 5. 스테이지 정의 — 7개

| 테이블 | 업무 컬럼 후보 | 키·주요 제약 |
|---|---|---|
| `stage` | stage_id, workspace_id(FK), name, description? | PK stage_id. 논리적인 플로우의 식별자 |
| `stage_version` | stage_version_id, stage_id(FK), version_no INTEGER, status VARCHAR(20), revision BIGINT, viewport_x DECIMAL(18,4), viewport_y DECIMAL(18,4), viewport_zoom DECIMAL(10,4) | PK stage_version_id, UNIQUE(stage_id, version_no), status=DRAFT/PUBLISHED, version_no > 0, revision >= 0, zoom > 0 |
| `stage_processor_node` | processor_node_id, stage_version_id(FK), client_key VARCHAR(100), processor_version_id(FK), label VARCHAR(200), position_x DECIMAL(18,4), position_y DECIMAL(18,4), parameters_json CLOB | PK processor_node_id, UNIQUE(stage_version_id, client_key) |
| `stage_processor_edge` | edge_id, stage_version_id(FK), source_processor_node_id(FK), source_processor_output_id(FK), target_processor_node_id(FK), target_processor_input_id(FK) | PK edge_id, UNIQUE(target_processor_node_id, target_processor_input_id); 입력 하나의 내부 공급원은 최대 1개 |
| `stage_input` | stage_input_id, stage_version_id(FK), input_name VARCHAR(100), description?, position_x DECIMAL(18,4), position_y DECIMAL(18,4) | PK stage_input_id, UNIQUE(stage_version_id, input_name) |
| `stage_input_binding` | binding_id, stage_input_id(FK), target_processor_node_id(FK), target_processor_input_id(FK) | PK binding_id, UNIQUE(target_processor_node_id, target_processor_input_id); 같은 외부 입력은 여러 노드에 연결 가능 |
| `stage_output` | stage_output_id, stage_version_id(FK), output_name VARCHAR(100), source_processor_node_id(FK), source_processor_output_id(FK), position_x DECIMAL(18,4), position_y DECIMAL(18,4) | PK stage_output_id, UNIQUE(stage_version_id, output_name) |

노드 좌표와 뷰포트는 표시 복원용입니다. 선택 상태·드래그 중 상태·실행 색상 같은 일시적인 UI 상태는 저장하지 않습니다. 스테이지 표시 이름은 현재 관리 정보이며 정의 재현의 기준은 고정 버전의 그래프·설정입니다.

stage_input은 실행 인자 이름이며 실제 dataset_id·version_id·artifact_id를 필수로 저장하지 않습니다. 데이터셋 선택과 확정 아티팩트 변환은 실행 바인딩 설계에서 별도로 다룹니다. 현재 구현된 데이터셋 버전과 미구현 불변 데이터셋 제안이 공존하므로, 아직 구현되지 않은 dataset.snapshot_artifact_id를 FK로 가정하지 않습니다.

### 5-1. 상위 파이프라인 정의 — 7개 (2026-11-30 구현)

| 테이블 | 업무 컬럼 후보 | 키·주요 제약 |
|---|---|---|
| `pipeline` | pipeline_id, workspace_id(FK), name, description? | PK pipeline_id |
| `pipeline_version` | pipeline_version_id, pipeline_id(FK), version_no INTEGER, status VARCHAR(20), revision BIGINT, viewport_x DECIMAL(18,4), viewport_y DECIMAL(18,4), viewport_zoom DECIMAL(10,4) | PK pipeline_version_id, UNIQUE(pipeline_id, version_no), DRAFT/PUBLISHED와 스테이지 버전의 동일 정책 |
| `pipeline_stage_node` | stage_node_id, pipeline_version_id(FK), client_key VARCHAR(100), stage_version_id(FK), label VARCHAR(200), position_x DECIMAL(18,4), position_y DECIMAL(18,4) | PK stage_node_id, UNIQUE(pipeline_version_id, client_key), 공개된 스테이지 버전 참조 |
| `pipeline_stage_edge` | edge_id, pipeline_version_id(FK), source_stage_node_id(FK), source_stage_output_id(FK), target_stage_node_id(FK), target_stage_input_id(FK) | PK edge_id, UNIQUE(target_stage_node_id, target_stage_input_id) |
| `pipeline_input` | pipeline_input_id, pipeline_version_id(FK), input_name VARCHAR(100), description?, position_x DECIMAL(18,4), position_y DECIMAL(18,4) | PK pipeline_input_id, UNIQUE(pipeline_version_id, input_name) |
| `pipeline_input_binding` | binding_id, pipeline_input_id(FK), target_stage_node_id(FK), target_stage_input_id(FK) | PK binding_id, UNIQUE(target_stage_node_id, target_stage_input_id) |
| `pipeline_output` | pipeline_output_id, pipeline_version_id(FK), output_name VARCHAR(100), source_stage_node_id(FK), source_stage_output_id(FK), position_x DECIMAL(18,4), position_y DECIMAL(18,4) | PK pipeline_output_id, UNIQUE(pipeline_version_id, output_name) |

상위 계층의 연결은 공개된 스테이지 입력·출력만 참조합니다. 내부 processor_input·processor_output에 직접 연결하지 않습니다. stage_input_binding이 스테이지 외부 입력을 내부 프로세서에 전달하고, stage_output이 내부 프로세서 출력을 외부에 노출합니다.

예: 파이프라인의 전처리 노드 출력 `images` → 학습 노드 입력 `training_images` → 해당 학습 스테이지의 stage_input_binding → 내부 학습 프로세서 입력 `data` 순으로 해석합니다.

상위 노드에서 내부 프로세서 파라미터를 직접 덮어쓰는 기능은 초기 범위에서 제외합니다. 공개 스테이지에 저장된 노드별 파라미터를 사용합니다. 실행 시 외부 매개변수 노출이 필요하면 별도 계약으로 설계합니다. 동일 공개 버전은 여러 상위 노드에서 재사용할 수 있고 새로운 버전이 기존 참조에 자동 반영되지 않습니다.

상위 JSON은 `stageNodes` 항목에 `stageVersionId`를 사용하고 `stageEdges`로 연결합니다. 하위 JSON의 `processorNodes`·`processorVersionId`·`processorEdges`와 혼용하지 않습니다. 후속 API는 `/api/pipelines`이며 아래 `/api/stages`는 스테이지 내부 프로세서 편집 API입니다.

### 6. 참조 무결성과 검증

- DB FK는 모두 NO ACTION입니다. 암묵적인 연쇄 삭제를 사용하지 않습니다. FK 조회 컬럼에 필요한 인덱스를 두되 PK·UNIQUE와 중복 생성하지 않습니다.
- 출발·도착 노드는 연결과 같은 stage_version에 속해야 합니다. source_processor_output_id는 출발 노드의 processor_version, target_processor_input_id는 도착 노드의 processor_version에 속해야 합니다. 외부 입력 연결·최종 출력도 동일하게 검사합니다.
- workspace_id는 processor·stage·pipeline 루트에서 파생합니다. 같은 공간의 프로세서·스테이지만 배치할 수 있습니다. 상위 연결의 출발·도착은 같은 pipeline_version에 속하고 참조 stage_input·stage_output은 각 배치 노드의 stage_version에 속해야 합니다. 내부/외부 공급원 유일성·DAG·공개 불변 규칙도 두 계층에 동일하게 적용합니다.
- 복합 소속 검증과 두 테이블에 걸친 입력 공급원 중복은 저장 서비스가 해당 버전을 잠근 트랜잭션 안에서 확인합니다. 단순 FK만으로 이 조건까지 보장한다고 간주하지 않습니다.
- 자기 연결·순환·중복 키·없는 포트·방향 오류·숫자 범위 초과·내부/외부 공급원 중복은 저장에서 거부합니다. 같은 출력을 여러 곳에 연결하는 fan-out은 허용합니다.
- DRAFT 저장은 빈 그래프, 연결되지 않은 노드, 필수 입력 미연결, 최종 출력 미지정을 허용합니다. 편집 도중 상태를 저장할 수 있어야 합니다.
- PUBLISHED 전환에는 하나 이상의 프로세서 노드와 최종 출력, 모든 필수 입력 공급원이 필요합니다. 외부 입력 선언은 하나 이상의 노드에 연결돼야 합니다. 선언된 포트 제약의 명백한 충돌과 매개변수의 필수·형식을 확인합니다. 실제 파일 내용 검증은 실행 책임입니다.

### 7. 전송 JSON과 매핑 예시

아래 API는 미제공 계약 초안입니다. 실제 UUID 대신 읽기 쉬운 예시 식별자를 사용했습니다. 프런트는 DB 컬럼명이나 SQL을 전송하지 않습니다.

```json
{
  "schemaVersion": 1,
  "expectedRevision": 3,
  "viewport": {"x": 0, "y": 0, "zoom": 1},
  "inputs": [
    {"key": "images", "name": "images", "position": {"x": 0, "y": 80}}
  ],
  "processorNodes": [
    {"key": "resize-1", "processorVersionId": "processor-version-fixed-id",
     "label": "이미지 크기 변경", "position": {"x": 250, "y": 80},
     "parameters": {"width": 224, "height": 224}}
  ],
  "processorEdges": [],
  "inputBindings": [
    {"inputKey": "images", "targetProcessorNodeKey": "resize-1", "targetPort": "images"}
  ],
  "outputs": [
    {"name": "resized", "sourceProcessorNodeKey": "resize-1", "sourcePort": "resized",
     "position": {"x": 500, "y": 80}}
  ]
}
```

내부 연결 예: `{"sourceProcessorNodeKey":"resize-1","sourcePort":"resized","targetProcessorNodeKey":"embed-1","targetPort":"images"}`.

- processorNodes → stage_processor_node, processorEdges → stage_processor_edge, inputs → stage_input, inputBindings → stage_input_binding, outputs → stage_output.
- key는 요청 안의 연결 식별자입니다. 서버가 DB UUID를 발급하고 key→UUID를 매핑합니다. 포트 이름은 고정 processor_version에 속한 포트 ID로 해석합니다.
- 노드의 parameters는 노드별 덮어쓰기입니다. 프로세서 기본값과 합친 값이 향후 실행에 사용됩니다. 실행 시 실제 값을 별도 기록하는 것은 후속 범위입니다.
- 조회 응답은 같은 구조와 현재 revision을 반환합니다. 노드 key를 보존하며 외부 입력 key는 input_name과 일치하게 제한합니다. React Flow 전용 속성은 서버로 그대로 전달하지 않습니다.

### 8. 저장·조회·공개 흐름

| 동작 | API 후보 | 의미 |
|---|---|---|
| 생성 | POST /api/stages | stage과 빈 DRAFT v1 생성, revision=0 |
| 정의 조회 | GET /api/stages/{id}/versions/{versionId} | 관계 데이터를 JSON으로 조립 |
| 작성본 저장 | PUT /api/stages/{id}/versions/{versionId}/definition | 그래프 전체 교체, expectedRevision 필수 |
| 공개 | POST /api/stages/{id}/versions/{versionId}/publish | 작성본 완전성 검사 후 PUBLISHED로 고정, expectedRevision 필수 |
| 다음 작성본 | POST /api/stages/{id}/versions | 기준 PUBLISHED 버전을 복사해 다음 번호 DRAFT 생성 |

초기는 스테이지당 열린 DRAFT 한 개만 허용합니다. 서버가 stage 행을 잠그고 확인합니다. 공개 버전은 수정하지 않고 새 작성본에서 변경합니다. revision은 작성본 충돌 감지 번호이며 공개 버전 번호와 구분합니다.

저장 서비스 처리:

1. 활성 계정, 필요한 기능 권한, 대상 공간의 활성 멤버십·관리 범위를 확인합니다. stageId와 versionId 소속도 확인합니다.
2. 버전 행 잠금 후 DRAFT 상태와 expectedRevision 일치를 확인합니다. 다르면 409로 반환하고 덮어쓰지 않습니다.
3. JSON 형식, 노드·포트 참조, 공급원 유일성, DAG 등을 검증하고 메모리에서 key→UUID를 구성합니다. 기존 노드 key는 같은 DB ID·생성 감사 정보를 보존하고 새 key만 ID를 발급합니다. 삭제 후 같은 key 재사용은 같은 작성본의 현재 요청 범위로만 취급합니다.
4. 단일 트랜잭션에서 삭제된 연결·출력·바인딩부터 제거하고, 노드·입력 변경을 반영한 다음 연결들을 저장합니다. 유지되는 연결은 자연 식별 조합으로 식별해 생성 감사 정보를 보존합니다. 임시로 참조를 제거해야 하는 변경도 같은 트랜잭션 안에서 처리합니다.
5. revision을 1 증가시키고 수정 감사 정보를 기록합니다. 실패하면 그래프 전체를 롤백합니다. 응답은 새 revision과 정규화된 정의입니다.

새 버전 복사는 stage 잠금 아래 max(version_no)+1로 번호를 정하고 모든 구성 행의 DB ID를 새로 발급합니다. client_key·포트 연결·설정은 새 ID로 매핑합니다. 공개 요청도 같은 잠금·revision 규칙을 사용해 저장과 경쟁하지 않게 합니다.

404는 대상 없음, 400은 구조·참조 오류, 409는 작성본 충돌·공개 버전 수정 시도로 구분합니다. 인증·권한 실패는 기존 401/403 계약을 유지합니다. 실행 중 결과나 아티팩트를 플로우 저장 트랜잭션에서 생성하지 않습니다.

## 대안과 장단점

| 대안 | 장점 | 비용·판단 |
|---|---|---|
| 전체 JSON 한 컬럼 | 저장·복원 단순 | 노드·포트 FK와 관계 조회가 약해 이번 목적에는 사용하지 않음 |
| 구조 정규화 + 매개변수만 JSON | 관계 조회·참조 검증과 가변 플러그인 설정을 함께 지원 | 제안안. 컬럼마다 EAV 테이블을 만들지 않음 |
| 변경된 노드마다 API 호출 | 부분 갱신 가능 | 초기에는 전체 정의 저장이 단순. 부분 PATCH는 필요할 때 검토 |
| 연결·외부 입력 공급원을 한 테이블로 통합 | 테이블 수 감소 | 서로 다른 공급원 FK와 조건부 NULL 규칙이 필요. 기존 모델대로 분리 |

## 보안·운영

권한 후보는 `stage:definition:read`, `stage:definition:create`, `stage:definition:update`, `stage:definition:publish`입니다. 실제 초기 역할 부여·관리 범위는 승인 후 확정합니다. 제한은 서비스 Method Security에 두고 공간 접근은 별도 검사합니다. 본문의 작업자·공간 소속을 신뢰하지 않습니다. 현재 미구현인 DENY 역할은 전제로 하지 않습니다.

초기 제안 관리 범위는 생성자 또는 공간 OWNER/ADMIN이며 조회는 활성 멤버십과 read 권한을 요구합니다. 공개도 관리 범위와 publish 권한을 요구합니다. 파라미터에는 비밀값을 저장하지 않고 실행 경로나 DB 접속 정보를 클라이언트에서 지정하지 않습니다.

## 구현 및 검증 계획

1. 사용자 모델 승인 후 테이블 정의서·DDL, 최소 카탈로그 준비 방식과 저장 DTO를 구체화합니다.
2. 서버 저장·조회와 트랜잭션을 구현하고, 같은 JSON 왕복 시 그래프·배치·설정이 유지되는지 확인합니다.
3. UI 편집·저장·재조회에 연결합니다. 빈 작성본 저장, 하나의 출력 분기, 데이터와 모델의 두 입력, 같은 프로세서 반복 배치를 확인합니다.
4. 잘못된 포트·순환·입력 중복 거부, 충돌 409, 실패 시 전체 롤백, 공개 불변, 다른 공간 접근 거부를 필요한 범위에서 검증합니다.

## 결정 및 결과

계층·명칭은 사용자 요청으로 확정했고 2026-11-30 스테이지 편집·저장 구현을 승인받았습니다. 구현 범위는 다음과 같습니다.

- 프로세서 카탈로그 4개 + 스테이지 정의 7개 우선 구현, 파이프라인 정의 7개 후속 구현.
- 포트당 아티팩트 하나, 여러 입력은 이름 있는 포트 여러 개로 표현.
- DRAFT는 미완성 저장 허용, PUBLISHED는 불변, 다음 버전으로 편집.
- 전체 정의 저장과 revision 충돌 검사, 관계 데이터는 정규화하고 가변 매개변수만 JSON.

초안에서는 사용자 확인 전 구현을 보류했습니다. 이후 승인·구현 범위는 아래 구현 결과를 따릅니다.

## 구현 결과 — 2026-11-30

- 사용자 지시로 프로세서 배치를 포함한 스테이지 생성·프런트·백엔드 구현을 승인받았습니다. [ADR-057](../../decisions/ADR-057-stage-flow-persistence.md)
- V33으로 processor 4개 + stage 7개 테이블을 구현했습니다. [현재 테이블 정의](../../db-schema/tables/stage/README.md). 상위 pipeline 7개는 미구현입니다.
- `/stages`의 React Flow 12 편집기: 공간·스테이지·버전 선택, 스테이지 생성, 프로세서 반복 배치, 좌표 이동·확대·축소, 포트 연결·노드/연결 삭제, 외부 입출력 추가, 표시 이름·JSON 매개변수 편집, 저장·재조회·공개·다음 작성본 생성.
- 서버 계약은 위 JSON 구조와 같습니다. 뷰포트·좌표 정밀도는 소수점 4자리이며 줌은 0.1~4입니다. 실제 viewport_zoom은 다른 좌표와 같은 DECIMAL(18,4)로 통일했습니다.
- 스테이지 출력은 공급 노드·포트 FK가 필수입니다. 출력 선언 자체를 생략하는 미완성 작성본은 저장 가능하지만 화면에 추가한 출력 노드는 연결하거나 삭제한 뒤 저장해야 합니다. 공개에는 출력이 하나 이상 필요합니다.
- local 전용 `R__local_z_stage_seed.sql`은 workspace seed 뒤에 실행되어 두 공통 공간에 크기 변경·학습·평가 예시를 등록합니다. 예시 code_ref는 실행 가능한 스크립트 배포물이 아니며 이번 기능은 정의 편집만 제공합니다. 운영에 예시를 등록하지 않습니다.
- common `R__09_stage_permissions.sql`은 read/create/update/publish 카탈로그만 추가하며 local seed에서 admin에 연결합니다. 생성은 활성 멤버+create, 조회·카탈로그는 활성 멤버+read, 수정·다음 작성본은 생성자 또는 공간 운영자+update, 공개는 같은 관리 범위+publish입니다.
- 카탈로그 등록 API, 포트 constraints_json 상세 계약·실파일 호환성, 매개변수 스키마 검사는 후속입니다. 현재 JSON 객체와 구조·포트·DAG·필수 연결을 검증합니다. 코드 배포와 실행을 완료한 것으로 표시하지 않습니다.
- 검증: Java 21, StageTest 5개 통과(저장 왕복·생성 감사 보존·공개 불변/복사·잘못된 그래프·권한·미완성 공개 거부·저장 도중 실패 롤백). 프런트 TypeScript·프로덕션 빌드 통과. 실제 local API와 headless Chromium에서 생성→배치→입출력 연결→매개변수 저장→새로고침 복원→공개→새 작성본을 확인했습니다.
- 스테이지 구현 당시 frontend/test/login.test.cjs는 39개 중 35개 통과, 4개 실패였습니다. 변경 전 HEAD에서도 동일 실패를 재현했습니다. 기존 데이터셋 편집기 prop 변경 및 제거된 restoreDatasetVersion을 사용하는 테스트이며 이번 구현에서 수정하지 않았습니다.
- local DB V33 적용 및 백엔드 기동 후 `/api/health` UP을 확인했습니다. 브라우저 확인용 스테이지는 local DB에 생성했습니다. 운영 DB에는 적용하지 않았습니다.

이번 구현 결과에 명시한 범위는 승인·구현 완료이며 나머지 상위 파이프라인·실행 기능은 후속 범위입니다.

### 기존 프런트 테스트 정상화 — 2026-11-30

사용자 지시로 실패 4건을 현재 계약에 맞춰 수정했습니다. 파일 편집기 테스트에 target 작업본 정보를 전달하고, 제거된 restoreDatasetVersion 대신 startDatasetVersionDraft의 독립 작업본 생성·409 안내·실패/취소 비재시도를 검증합니다. 이전 선택 삭제 부재 검증은 현재 작업본의 선택 삭제 제공·미선택 비활성 검증으로 변경했습니다. 테스트는 삭제하지 않았으며 제품 소스·백엔드·DB는 변경하지 않았습니다. `node frontend/test/login.test.cjs` 결과 39개 모두 통과, 실패 0개입니다.

## 파이프라인 구현 결과 — 2026-11-30

사용자의 파이프라인 구현 지시로 상위 7개 테이블과 프런트·백엔드를 구현했습니다. [ADR-058](../../decisions/ADR-058-pipeline-definition-persistence.md), [테이블 정의](../../db-schema/tables/pipeline/README.md), [API](../../api/api.md#파이프라인-정의-편집--2026-11-30)를 따릅니다. 이제 프로세서 4개·스테이지 7개·파이프라인 7개 모두 구현됐으며 실행 엔진은 미구현입니다.

- V34는 pipeline·pipeline_version·pipeline_stage_node·pipeline_stage_edge·pipeline_input·pipeline_input_binding·pipeline_output을 생성합니다. 공개된 같은 공간의 stage_version과 그 외부 포트만 참조합니다. 새 스테이지 버전으로 자동 갱신하지 않습니다.
- `/pipelines` React Flow 페이지에서 공간·파이프라인·버전 선택, 생성, 공개 스테이지 반복 배치·좌표 이동·입출력 연결·삭제·표시 이름 편집·저장·불러오기·공개·새 작성본 생성을 제공합니다. 선택 노드에서 참조 스테이지 정의를 별도 탭으로 열 수 있습니다. 내부 프로세서 매개변수 편집은 제공하지 않습니다.
- 계약은 stageNodes/stageVersionId/stageEdges 및 sourceStageNodeKey/targetStageNodeKey를 사용합니다. 파이프라인 출력은 마지막 노드뿐 아니라 중간 노드 출력도 노출할 수 있습니다.
- 스테이지 외부 입력의 required는 stage_input_binding에 연결된 processor_input 중 required=true가 있는지로 계산합니다. 선택 입력만 연결된 외부 입력은 상위 필수 입력으로 요구하지 않습니다.
- 전체 정의 교체·revision·버전 행 잠금·공개 불변·관리 범위·DAG·공급원 유일성·생성 감사 보존은 스테이지와 같은 원칙을 사용합니다. 공통 그래프 프레임워크나 실행기 추상화를 새로 추가하지 않았습니다.
- common R__10은 pipeline:definition:read/create/update/publish 권한 정의만 생성하며 local 전용 R__local_pipeline_permissions에서 admin에 부여합니다. 운영 역할 부여와 공개 스테이지 준비는 명시적으로 수행해야 합니다. 예시 파이프라인을 운영에 자동 등록하지 않습니다.
- 검증: PipelineTest 6개 + StageTest 5개 총 11개 통과, 기존 프런트 테스트 39개 통과, TypeScript·프로덕션 빌드 통과. 공개/동일 공간 제한, 버전 고정, 관계형 왕복·생성 감사 보존, 공개 불변·새 작성본, 충돌 409, 순환·잘못된 포트·공급원 중복, 실패 시 롤백·권한을 확인했습니다.
- 실제 local API와 headless Chromium에서 공개 스테이지 준비→파이프라인 생성→같은 스테이지 두 노드 배치→외부 입력·노드 연결·최종 출력→저장→새로고침 복원→공개→새 작성본을 확인했습니다. 브라우저 오류는 없었습니다. local DB에 확인용 스테이지·파이프라인을 생성했으며 운영 DB는 변경하지 않았습니다.
- 기존 local 앱 프로세스를 확인해 종료한 뒤 기존 Linux 기동 스크립트로 백엔드를 재기동하고 `/api/health` UP을 확인했습니다. DB 파일 삭제나 기존 데이터 변경은 하지 않았습니다.

본문에서 파이프라인 후속·미구현으로 표현한 부분은 스테이지 구현 당시 이력이며 위 상위 정의 저장 범위는 이번에 구현 완료했습니다. 실제 실행·결과 아티팩트 바인딩·작업 스케줄링은 여전히 후속입니다.

2026-12-01 스테이지 실행 엔진을 구현했습니다. 본문의 실행 미구현 설명은 정의 저장 당시 이력이며 현재 스테이지 실행 계약·검증은 [파이썬 플러그인 실행 구현](python-plugin-stage-design.md#실행-엔진-구현--2026-12-01)을 따릅니다. 상위 파이프라인 실행은 이번에 포함하지 않았습니다.
