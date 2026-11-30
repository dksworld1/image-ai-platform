# `stage_processor_edge` 테이블 정의

- 목적: 프로세서 출력에서 입력으로 이어지는 연결
- 상태: V33 구현, local·테스트 DB 적용. 운영 미적용
- 데이터소스: app
- 기준일: 2026-11-30

## 컬럼

| 컬럼 | 형식 | NULL | 기본값 |
|---|---|---|---|
| `edge_id` | `VARCHAR(36)` | 불가 | `없음` |
| `stage_version_id` | `VARCHAR(36)` | 불가 | `없음` |
| `source_processor_node_id` | `VARCHAR(36)` | 불가 | `없음` |
| `source_processor_output_id` | `VARCHAR(36)` | 불가 | `없음` |
| `target_processor_node_id` | `VARCHAR(36)` | 불가 | `없음` |
| `target_processor_input_id` | `VARCHAR(36)` | 불가 | `없음` |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `updated_at` | `TIMESTAMP WITH TIME ZONE` | 불가 | `CURRENT_TIMESTAMP` |
| `created_by` | `VARCHAR(100)` | 불가 | `'0'` |
| `updated_by` | `VARCHAR(100)` | 불가 | `'0'` |

## 키·참조·제약

- `PRIMARY KEY (edge_id)`
- `CONSTRAINT fk_stage_processor_edge_stage_version_id FOREIGN KEY (stage_version_id) REFERENCES stage_version(stage_version_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `CONSTRAINT fk_stage_processor_edge_source_processor_node_id FOREIGN KEY (source_processor_node_id) REFERENCES stage_processor_node(processor_node_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `CONSTRAINT fk_stage_processor_edge_source_processor_output_id FOREIGN KEY (source_processor_output_id) REFERENCES processor_output(processor_output_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `CONSTRAINT fk_stage_processor_edge_target_processor_node_id FOREIGN KEY (target_processor_node_id) REFERENCES stage_processor_node(processor_node_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `CONSTRAINT fk_stage_processor_edge_target_processor_input_id FOREIGN KEY (target_processor_input_id) REFERENCES processor_input(processor_input_id) ON DELETE NO ACTION ON UPDATE NO ACTION`
- `UNIQUE(target_processor_node_id,target_processor_input_id)`
- 인덱스: `idx_stage_processor_edge_source_processor_node_id(source_processor_node_id)`

공통 감사 필드는 [공통 규칙](../../schema-rules.md)을 따릅니다. 생성 정보는 저장·복사 정책에 맞게 보존하며 사용자 작업자는 서버가 확인한 user_key입니다.

작성본의 그래프 교체는 단일 트랜잭션입니다. 공개 버전은 수정하지 않습니다. 같은 정의 버전·프로세서 포트 소속, 내부·외부 입력 공급원 중복, 순환 여부는 저장 서비스에서 검증하며 단순 FK만으로 보장하지 않습니다. 상세는 [저장 제안서의 구현 결과](../../../plans/backend/pipeline-flow-persistence-design.md#구현-결과--2026-11-30)를 따릅니다.
