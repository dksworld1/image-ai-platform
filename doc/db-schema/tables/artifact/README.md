# 아티팩트·파일 테이블 정의

- 종류: 현재 테이블 정의
- 갱신일 · 2026-12-31
- 구현 · app DB의 V26, V49, V60, V65 및 공통 seed V66. [ADR-049](../../../decisions/ADR-049-artifact-file-unification.md)

모든 테이블에 created_at·updated_at(TIMESTAMP(6) WITH TIME ZONE NOT NULL), created_by·updated_by(VARCHAR(100) NOT NULL)를 둡니다. 작업자는 내부 user_key이며 시스템 작업자는 '0'입니다. 아래 표 외에 이 공통 컬럼이 포함됩니다. 모든 FK는 부모 삭제 연쇄 없이 참조를 보존합니다.

## artifact

| 컬럼 | 타입·제약 | 의미 |
|---|---|---|
| artifact_id | VARCHAR(36) PK | 서버 UUID, 내용의 고정 버전 |
| workspace_id | VARCHAR(36) NOT NULL FK workspace | 귀속 공간 |
| data_type | VARCHAR(100) NOT NULL | 데이터 종류, 플랫폼 열거형 강제 없음 |
| schema_name | VARCHAR(200) NULL | 선택 스키마 이름 |
| schema_version | VARCHAR(100) NULL | 선택 스키마 버전, 이름과 함께 지정 |
| status | VARCHAR(20) NOT NULL CHECK | WRITING·AVAILABLE·FAILED |
| description | VARCHAR(2000) NULL | 설명 |
| retention_until | TIMESTAMP(6) WITH TIME ZONE NULL | 보관 검토 시점 |
| protected_flag | BOOLEAN NOT NULL | 보호 메타데이터, 기본 false를 서비스에서 명시 |

조회 인덱스: (workspace_id, created_at). WRITING→AVAILABLE 또는 FAILED만 제공합니다. AVAILABLE·FAILED에서는 파일 변경·상태 되돌리기를 금지합니다.

## artifact_file

| 컬럼 | 타입·제약 | 의미 |
|---|---|---|
| file_id | VARCHAR(36) PK | 서버 UUID |
| artifact_id | VARCHAR(36) NOT NULL FK artifact | 소속 아티팩트 |
| internal_name | VARCHAR(1024) NOT NULL | 아티팩트 내 논리 상대 이름 |
| root_key | VARCHAR(100) NOT NULL | 서버 설정의 저장 루트 키 |
| relative_path | VARCHAR(2048) NOT NULL | 저장 루트 기준 상대 경로 |
| media_type | VARCHAR(200) NOT NULL | 업로더가 선언한 MIME 형식 |
| size_bytes | BIGINT NOT NULL CHECK >= 0 | 실측 바이트 수, 빈 파일 허용 |
| checksum_algorithm | VARCHAR(20) NOT NULL CHECK SHA-256 | 체크섬 방식 |
| checksum | VARCHAR(64) NOT NULL | 소문자 SHA-256 |
| deleted_at | TIMESTAMP(6) WITH TIME ZONE NULL | 실체 삭제 시각 예약 필드, 현재 NULL |

UNIQUE: (artifact_id, internal_name), (root_key, relative_path). 업로드가 성공한 파일 행만 저장하므로 기록 중 아티팩트라도 파일 행의 크기·체크섬은 확정값입니다. 실패한 업로드는 행을 남기지 않습니다. 절대 경로를 저장하지 않습니다.

V49는 미보호 실행 출력을 작업 디렉터리에서 참조할 수 있도록 `relative_path`를 `VARCHAR(200)`에서 `VARCHAR(2048)`로 확장합니다. 기존 `artifact UUID / file UUID` 형식의 저장 경로는 보존됩니다. 출력 처리 구현 상태는 [GPU-08](../../../plans/gpu-execution-implementation-plan.md#gpu-08-아티팩트-저장과-중복-방지)을 참조합니다.

V60에서 폐기된 셋 테이블 세 개를 정리합니다. 기존 셋이 있는 경우에만 `legacy_` 접두사를 붙여 보존합니다. [ADR-130](../../../decisions/ADR-130-retire-artifact-sets.md) · [아티팩트셋 테이블 이력](../../../archive/artifact-set/README.md)

## artifact_provenance

- artifact_id VARCHAR(36) PK 및 artifact FK. 부모에서 공간, 생성자, 생성 시각을 조회한다. 공통 감사 필드는 출처 기록 자체의 생성·변경 이력이다.
- origin_type VARCHAR(24) NOT NULL과 recorded_via VARCHAR(16) NOT NULL(CAPTURED 또는 BACKFILL)을 둔다. 출처 미확인은 행이 없다.
- PROCESSOR_OUTPUT은 attempt_output_id VARCHAR(36) UNIQUE 필수다. artifact_id와 함께 processor_attempt_output을 참조하는 복합 FK로 대상 일치를 보장한다. IMPORT는 실행·원본 필드가 없다.
- DATASET_VERSION, LABEL_VERSION은 dataset_id, dataset_version_id(각 VARCHAR(36))를 보존한다. dataset_name VARCHAR(200), dataset_version_no INTEGER는 확보한 시점의 값이다. 전자는 dataset_kind VARCHAR(10)로 images/files/both를 기록하고 후자는 label_version_id VARCHAR(36)를 필수로 두며 label_name VARCHAR(200), label_version_no INTEGER를 기록한다. 원본 삭제를 차단하지 않도록 스냅샷 ID에는 FK가 없다.
- [V65 DDL](../../../../backend/src/main/resources/db/migration/app/V65__artifact_provenance.sql)과 [V66 이관](../../../../backend/src/main/resources/db/seed/app/common/V66__backfill_artifact_provenance.sql)을 참조한다.
