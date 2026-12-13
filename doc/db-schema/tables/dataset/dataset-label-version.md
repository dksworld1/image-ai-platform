# 데이터셋 라벨 버전 테이블 정의

- 종류: 현재 테이블 정의
- 갱신일: 2026-12-13
- 구현: app V37__create_dataset_label_versions.sql
- 결정: [ADR-063](../../../decisions/ADR-063-dataset-label-snapshots.md)

| 테이블 | 업무 컬럼 | 키와 참조 |
|---|---|---|
| `dataset_label_version` | `label_version_id VARCHAR(36)`, `version_id VARCHAR(36)`, `version_number INTEGER`, `name VARCHAR(200)` | PK `label_version_id`, FK `version_id`, UNIQUE `(version_id, version_number)`, UNIQUE `(label_version_id, version_id)` |
| `dataset_label_definition` | `label_version_id VARCHAR(36)`, `name VARCHAR(200)` | PK `(label_version_id, name)`, FK `label_version_id` |
| `dataset_label_image` | `label_version_id VARCHAR(36)`, `version_id VARCHAR(36)`, `image_id VARCHAR(36)`, `attributes_json CLOB` | PK `(label_version_id, image_id)`, 복합 FK로 라벨 버전과 해당 데이터셋 버전의 이미지 범위를 검증 |
| `dataset_image_label` | `label_version_id VARCHAR(36)`, `image_id VARCHAR(36)`, `label_name VARCHAR(200)`, `attributes_json CLOB` | PK `(label_version_id, image_id, label_name)`, 복합 FK로 같은 스냅샷의 이미지와 라벨 정의를 참조 |

`attributes_json`만 NULL을 허용합니다. 모든 테이블에 공통 감사 컬럼을 두며 작업자는 내부 `user_key`입니다. 라벨 버전 번호는 데이터셋 버전 안에서 1부터 증가합니다. 생성은 기존 데이터셋 행 잠금과 app 트랜잭션을 사용합니다. 데이터셋 버전의 논리 삭제 시 연결된 라벨 스냅샷 행은 보존됩니다.

## dataset_label_set

app V38에서 추가합니다. `label_set_id VARCHAR(36)`가 PK이며 `dataset_id VARCHAR(36)`는 데이터셋 FK입니다. `name VARCHAR(200)`과 순서 있는 라벨 이름 배열을 담는 `labels_json CLOB`을 저장합니다. 공통 감사 컬럼을 포함해 모든 컬럼이 필수입니다. `(dataset_id, name)`은 고유하며 부모 데이터셋 물리 삭제 시 함께 삭제됩니다. [ADR-064](../../../decisions/ADR-064-dataset-label-sets.md)
