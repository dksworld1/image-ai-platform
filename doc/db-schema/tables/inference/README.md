# 모델 추론 테이블

- 데이터소스: app
- 상태 · V40 구현. V50에서 입력 준비와 확정 아티팩트 참조 추가
- 기준일 · 2026-12-24

| 테이블 | 목적 |
|---|---|
| [model_inference_run](model-inference.md#model_inference_run) | 추론 접수·상태·입력 준비 선점·공개 파이프라인 및 기존 스테이지 실행 연결 |
| [model_inference_input](model-inference.md#model_inference_input) | 포트별 원본 참조, 접수 당시 표시 이름 및 확정 아티팩트 참조 |

[구현 흐름](../../../plans/backend/model-inference-workflow.md) · [ADR-136](../../../decisions/ADR-136-inference-pipeline.md) · [ADR-068](../../../decisions/ADR-068-stage-first-model-inference.md)
