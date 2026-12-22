# 데이터셋 라벨 버전 테이블 정의

- 종류: 현재 테이블 정의
- 갱신일: 2026-12-22
- 구현: app V37, V38, V45, V46, V47
- 결정: [ADR-063](../../../decisions/ADR-063-dataset-label-snapshots.md)

| 테이블 | 업무 컬럼 | 키와 참조 |
|---|---|---|
| `dataset_label_version` | `label_version_id VARCHAR(36)`, `version_id VARCHAR(36)`, `version_number INTEGER`, `name VARCHAR(200)`, `label_set_id VARCHAR(36)`, `is_deleted BOOLEAN NOT NULL DEFAULT FALSE` | PK `label_version_id`, FK `version_id`, FK `label_set_id` → `dataset_label_set` ON DELETE SET NULL, UNIQUE `(version_id, version_number)`, UNIQUE `(label_version_id, version_id)` |
| `dataset_label_definition` | `label_version_id VARCHAR(36)`, `name VARCHAR(200)`, `settings_json CLOB` | PK `(label_version_id, name)`, FK `label_version_id` |
| `dataset_label_image` | `label_version_id VARCHAR(36)`, `version_id VARCHAR(36)`, `image_id VARCHAR(36)`, `attributes_json CLOB` | PK `(label_version_id, image_id)`, 복합 FK로 라벨 버전과 해당 데이터셋 버전의 이미지 범위를 검증 |
| `dataset_image_label` | `label_version_id VARCHAR(36)`, `image_id VARCHAR(36)`, `label_name VARCHAR(200)`, `attributes_json CLOB` | PK `(label_version_id, image_id, label_name)`, 복합 FK로 같은 스냅샷의 이미지와 라벨 정의를 참조 |

`attributes_json`과 `settings_json`은 NULL을 허용합니다. 모든 테이블에 공통 감사 컬럼을 두며 작업자는 내부 `user_key`입니다. 라벨 버전 번호는 데이터셋 버전 안에서 1부터 증가합니다. 생성은 기존 데이터셋 행 잠금과 app 트랜잭션을 사용합니다. 데이터셋 버전의 논리 삭제 시 연결된 라벨 스냅샷 행은 보존됩니다.

## dataset_label_set

app V38에서 추가합니다. `label_set_id VARCHAR(36)`가 PK이며 `dataset_id VARCHAR(36)`는 데이터셋 FK입니다. `name VARCHAR(200)`과 순서 있는 라벨 이름 배열을 담는 `labels_json CLOB`을 저장합니다. V38의 컬럼은 공통 감사 컬럼을 포함해 모두 필수입니다. `(dataset_id, name)`은 고유하며 부모 데이터셋 물리 삭제 시 함께 삭제됩니다. [ADR-064](../../../decisions/ADR-064-dataset-label-sets.md)

V45에서 두 테이블에 추가한 `settings_json CLOB`은 기존 행에 NULL을 허용합니다. `dataset_label_set`에는 라벨명별 설정을, `dataset_label_definition`에는 해당 라벨의 표시 이름·색상·설명·속성 정의를 저장합니다. [ADR-075](../../../decisions/ADR-075-label-settings.md)

V46의 `dataset_label_version.label_set_id`는 매핑 저장 시 선택한 라벨셋을 가리킵니다. 기존 라벨 버전 저장 또는 새 라벨 버전 생성에서 이미지 매핑과 같은 트랜잭션으로 갱신합니다. 기존 버전과 라벨셋을 선택하지 않고 생성한 버전은 NULL입니다. [ADR-077](../../../decisions/ADR-077-remember-label-set.md)

V47의 `dataset_label_version.is_deleted`는 삭제 표시입니다. 삭제 시 버전 행의 수정 감사 컬럼을 갱신하며 매핑 및 과거 학습 참조를 보존합니다. 번호 발급은 삭제된 버전도 포함합니다. [ADR-078](../../../decisions/ADR-078-label-version-deletion.md)
