# 모델 학습 테이블

- 데이터소스: app
- 상태 · V39 구현·테스트 및 별도 local 미리보기 DB 적용. V50에서 입력 준비 이력 확장
- 기준일 · 2026-12-24

| 테이블 | 목적 |
|---|---|
| [model_training_run](model-training-run.md) | 이미지·라벨·스테이지 선택, 입력 복사본, 입력 준비 선점 및 실제 실행 연결 |

[사용 흐름](../../../plans/backend/model-training-workflow.md) · [ADR-067](../../../decisions/ADR-067-model-training-workflow.md)


2026-12-15: 모델 목록은 성공한 model_training_run의 stage_run_output→stage_output(model)→AVAILABLE artifact 조회로 구성하며 모델 전용 테이블을 추가하지 않았다. 모델 내용과 지표는 model.json에 보존한다. [ADR-069](../../../decisions/ADR-069-image-classification-workflow.md).
