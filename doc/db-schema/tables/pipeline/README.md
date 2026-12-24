# 파이프라인 테이블 정의

- 상태: V34 구현·테스트 및 local 적용. 운영 미적용
- 기준일: 2026-11-30
- 데이터소스: app
- [정의 저장 모델](../../../plans/backend/pipeline-flow-persistence-design.md), [API](../../../api/api.md#파이프라인-정의-편집--2026-11-30)

| 테이블 | 목적 |
|---|---|
| [pipeline](pipeline.md) | 파이프라인 관리 정보 |
| [pipeline_version](pipeline-version.md) | 정의 버전·공개 상태·충돌 번호·뷰포트 |
| [pipeline_stage_node](pipeline-stage-node.md) | 공개된 스테이지 버전을 배치한 노드 |
| [pipeline_input](pipeline-input.md) | 파이프라인 외부 입력 |
| [pipeline_stage_edge](pipeline-stage-edge.md) | 스테이지 출력에서 다른 스테이지 입력으로 전달하는 연결 |
| [pipeline_input_binding](pipeline-input-binding.md) | 외부 입력을 스테이지 노드에 전달하는 연결 |
| [pipeline_output](pipeline-output.md) | 실행 결과로 노출할 스테이지 출력의 이름 |
| [파이프라인 실행](pipeline-execution.md) | V53 실행·입력·출력 및 스테이지 연결 |

정의는 실제 아티팩트·실행 상태를 저장하지 않습니다. pipeline_output은 중간 또는 마지막 스테이지 출력의 이름을 노출하며 실파일을 복제하지 않습니다. 모든 FK는 NO ACTION이고 공개 스테이지는 기존 서비스에서 불변으로 유지됩니다.
