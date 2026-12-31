# 아키텍처

개발자 도구는 활성 계정의 `developer` 역할을 서버에서 조회해 화면과 샘플 폼 입력을 활성화합니다. 샘플도 기존 업무 화면 및 API를 통해 저장합니다. 로컬 admin 초기 역할 부여는 local seed에서 수행합니다. [ADR-065](../decisions/ADR-065-developer-sample-shortcuts.md)

## 최초 데이터셋 편집본 — 2026-12-15

DatasetVersionService는 원본 데이터셋 행을 잠그고 공개 목록에 남은 버전과 편집본이 없을 때 기준 버전 없는 작업용 데이터셋을 생성합니다. 파일은 기존 편집 API로 관리하고 확정 시에만 스냅샷을 생성합니다. [ADR-071](../decisions/ADR-071-initial-dataset-draft.md)

## 데이터셋 버전 스냅샷 — 2026-11-23

DatasetVersionService·DatasetVersionDao/MyBatis 구현과 V27의 3개 테이블을 기존 dataset 모듈에 추가했습니다. 현재 활성 파일 구성과 당시 이름·설명을 dataset 행 잠금 안에서 일괄 캡처하며 파일 바이트는 재사용합니다. 기존 이미지·데이터 파일의 추가·교체·논리 삭제·설명 변경도 동일 행을 먼저 잠그므로 캡처와 직렬화됩니다. 실패 시 전체 롤백하며 같은 데이터셋의 버전 번호는 고유합니다.

버전 read/create 기능 권한과 활성 공간 멤버십을 검사하고 생성에는 기존 관리 범위를 추가 적용합니다. 과거 파일 읽기는 현재 is_deleted 필터를 사용하지 않고 버전 구성에서 파일 위치를 확인합니다. DatasetService.delete는 확정 버전이 있으면 409로 거부하고 DB FK도 부모·참조 파일 삭제를 보호합니다. 확정 당시의 내용은 보존합니다. 삭제 시에는 [ADR-056](../decisions/ADR-056-dataset-version-deletion.md)에 따라 삭제 표시만 갱신합니다. 과거 버전으로 현재 편집본을 준비하는 restore는 별도 권한과 데이터셋 잠금 안에서 기존 파일 ID를 재활성화하며, 모든 확정 스냅샷은 그대로 보존합니다. [ADR-053](../decisions/ADR-053-edit-from-dataset-version.md)을 따릅니다. [ADR-052](../decisions/ADR-052-dataset-version-snapshots.md), [API](../api/api.md#데이터셋-전체-목록-버전--2026-11-23)를 따릅니다.

[ADR-073](../decisions/ADR-073-version-additional-descriptions.md)에 따라 버전 전체와 각 이미지·데이터 파일의 추가 설명을 별도로 관리합니다. DatasetVersionService가 데이터셋을 잠그고 대상 버전을 확인한 뒤, MyBatis의 조건부 UPDATE로 해당 행의 수정 시각을 비교하면서 추가 설명과 수정 감사 정보만 저장합니다.


## 데이터셋 라벨 스냅샷 — 2026-12-13

라벨 관리 화면은 `write-excel-file`과 `read-excel-file`을 필요할 때 불러와 브라우저에서 엑셀을 생성하고 읽습니다. 업로드한 입력값은 검증 후 편집 상태에 적용하고, 사용자가 저장할 때 기존 라벨 스냅샷 API로 전송합니다. [ADR-074](../decisions/ADR-074-label-workbook.md)

`dataset` 모듈의 DatasetLabelService는 영구 데이터셋 버전에 속하는 라벨 스냅샷을 관리합니다. MyBatisDatasetLabelDao는 일반 세션으로 버전과 라벨셋을 처리하고 MyBatisDatasetLabelBatchDao는 전용 배치 세션으로 정의·이미지·매핑을 일괄 저장합니다. 두 세션은 [ADR-127](../decisions/ADR-127-mybatis-label-batch.md)에 따라 같은 app 트랜잭션을 사용합니다. 기존 데이터셋 잠금으로 라벨 버전 번호 발급과 부모 버전의 삭제를 직렬화하고, 정의·전체 이미지·다중 라벨 매핑을 app 트랜잭션에서 확정합니다. 데이터셋 이미지 바이트는 기존 버전과 공유합니다. [ADR-063](../decisions/ADR-063-dataset-label-snapshots.md), [테이블 정의](../db-schema/tables/dataset/dataset-label-version.md)

데이터셋의 재사용 라벨셋은 V38의 `dataset_label_set`에 저장합니다. V46부터 라벨 버전마다 마지막으로 저장한 `label_set_id`를 참조해 편집 화면에서 최신 라벨셋을 불러옵니다. 저장된 스냅샷은 버전을 저장할 때만 갱신합니다. [ADR-064](../decisions/ADR-064-dataset-label-sets.md), [ADR-076](../decisions/ADR-076-label-set-selection.md), [ADR-077](../decisions/ADR-077-remember-label-set.md)

V45부터 라벨셋과 버전별 라벨 정의가 표시 설정과 속성 정의를 보관합니다. DatasetLabelService가 라벨별 속성 타입과 필수 입력을 검증합니다. 기존 학습 파일에는 라벨명과 이미지별 실제 속성값을 전달합니다. [ADR-075](../decisions/ADR-075-label-settings.md)

라벨 버전 덮어쓰기는 같은 데이터셋 행 잠금 아래서 버전 헤더의 수정 감사 정보와 정의·매핑·속성을 갱신합니다. 상세 조회는 반복 읽기 트랜잭션에서 스냅샷을 조립합니다. [ADR-066](../decisions/ADR-066-overwrite-label-version.md)

라벨 버전 삭제는 V47의 삭제 표시로 처리합니다. 관리 및 신규 학습 조회에서 제외하고 기존 학습 이력의 버전 참조와 접수 시 생성한 라벨 매핑 아티팩트를 보존합니다. [ADR-078](../decisions/ADR-078-label-version-deletion.md)

## 아티팩트와 파일 — 2026-11-21

`artifact` 모듈은 service/dao/domain 경계를 사용합니다. 아티팩트 생명주기는 프로세스 내부 서비스에서 관리합니다. [ADR-051](../decisions/ADR-051-in-process-artifact-lifecycle.md) ArtifactService는 WorkspaceService로 활성 공간 멤버십을 확인하고 @PreAuthorize로 pipeline:artifact 기능 권한을 검사합니다. MyBatisArtifactDao는 명시적인 appSqlSessionTemplate과 appTransactionManager를 사용하며 활성 테이블은 artifact, artifact_file, artifact_provenance입니다. [ADR-137](../decisions/ADR-137-artifact-provenance.md)에 따라 읽기 전용 ArtifactController와 ProvenanceService가 생성 계통·사용 이력을 제공합니다. 원본 변환과 시도 출력의 출처는 해당 업무 트랜잭션에서 함께 저장합니다.

ArtifactService는 storage 모듈의 ArtifactStorage 인터페이스를 사용합니다. 구현체 LocalFileStorage는 루트 키를 로컬 경로로 해석하고 파일 입출력과 실측 크기·SHA-256 계산을 담당합니다. ArtifactService는 파일 검증 결과를 메타데이터와 비교해 아티팩트를 확정하고, DB 롤백 시 저장 파일 삭제를 요청합니다. [ADR-050](../decisions/ADR-050-artifact-storage-interface.md)

파일 기록과 DB는 단일 트랜잭션이 아니므로 롤백 시 파일 삭제를 보상합니다. 비정상 프로세스 종료에 따른 고아 파일 정리는 후속입니다. 실행·프로비넌스·보존/삭제 정책 전체와 NAS/S3는 구현하지 않았습니다. [ADR-049](../decisions/ADR-049-artifact-file-unification.md)


## 이미지 설명 편집 — 2026-11-13

[ADR-042](../decisions/ADR-042-image-descriptions.md)에 따라 이미지 설명은 버전 행과 이벤트 이력에 저장합니다. 업로드 모달은 파일마다 description을 전송하고, 목록은 원본·임시 편집·선택을 분리해 선택된 실제 변경만 단일 PATCH로 보냅니다. DatasetImageService는 image:update와 대상 범위를 검사하고 데이터셋 행 잠금 안에서 설명·수정 감사 값·UPDATE 스냅샷을 한 트랜잭션으로 반영합니다. 한 행 실패 시 전부 롤백하며 새 파일 버전은 만들지 않습니다. 컨트롤러의 DTO 검증과 서비스 정규화 외에 별도 편집 프레임워크는 추가하지 않았습니다.

2026-11-13 이미지 최초 등록일시: 이미지 조회 SQL은 보존된 이전 버전 연결을 따라 버전 1의 created_at을 firstRegisteredAt으로 계산합니다. 같은 파일명 전체의 최솟값을 사용하지 않으며 DB 컬럼·별도 요청은 추가하지 않습니다. 응답의 현재 버전 createdAt과 구분하고 최초 시각의 상세 계약은 [API](../api/api.md#get-apidatasetsdatasetidimages)에 둡니다.

## 이미지 선택 삭제 — 2026-11-13

[ADR-041](../decisions/ADR-041-image-logical-deletion.md)에 따라 이미지 서비스에 delete 권한·대상 조건을 검사하는 단건 논리 삭제를 추가했습니다. 기존 데이터셋 행 잠금·삭제 표시 DAO·DELETE 이력을 재사용하며 파일을 제거하지 않습니다. 컨트롤러는 204/404 HTTP 경계만 처리합니다. 프런트는 기존 목록 그리드의 선택·확인·순차 삭제·부분 실패 표시를 적용합니다. 아래 이미지 delete API 미구현 설명은 이전 단계 기록입니다.

## 이미지 기능 권한 분리 — 2026-11-13

[ADR-040](../decisions/ADR-040-image-permissions.md)에 따라 DatasetImageService의 @PreAuthorize는 이미지 read·upload·update와 이미지 대상 조건을 AND로 검사합니다. 데이터셋 상세 서비스 의존성을 제거했고 대상 SQL은 이미지 매퍼에서 독립 관리합니다. 이미지 관리의 데이터셋 선택도 이미지 read 전용 target API를 사용합니다. 따라서 이미지 read만 부여받은 활성 멤버가 데이터셋 read 없이 이미지 목록·원본·썸네일을 사용할 수 있습니다.

현재 이미지 쓰기의 대상 조건은 활성 멤버이면서 공간 운영자 또는 데이터셋 생성자입니다. canUpload·canUpdate를 별도 진입점으로 두고 실제 쓰기 SQL에서도 조건을 확인합니다. 추후 일반 사용자의 이미지 소유·상태 등에 따른 조건을 추가할 때는 사전 판정과 쓰기 SQL을 함께 변경합니다. 별도 정책 엔진·테이블은 만들지 않았습니다. 이미지 delete는 카탈로그만 등록하고 개별 삭제 API는 아직 없습니다. 데이터셋 삭제의 잠금·조건은 데이터셋 DAO에서 관리하며 하위 이미지 이력·정리에 이미지 기능 권한을 추가 요구하지 않습니다.

## 이미지 버전·작업 이력·원본 확인 — 2026-11-13

[ADR-039](../decisions/ADR-039-image-version-history.md)에 따라 일반/수정 업로드는 같은 저장 루틴을 사용하되 명시적인 replaceExisting=true만 기존 활성 원본명을 교체합니다. 업로드와 데이터셋 삭제가 같은 데이터셋 행 잠금을 사용하여 현재 버전 판정·삭제 표시·새 버전 추가를 직렬화합니다. DB의 활성 이름 UNIQUE는 중복 현재 행을 막습니다. 이미지 DAO가 버전 메타데이터와 별도 이력 스냅샷을 같은 app 트랜잭션으로 저장하며 HTTP 규칙은 컨트롤러에 둡니다.

목록·개수·썸네일·원본 조회는 삭제 표시 버전을 제외합니다. 등록자·수정자는 user_key로 현재 로그인 ID·실명을 LEFT JOIN합니다. 버전 교체 시 이전 파일·행을 보존합니다. 데이터셋 삭제는 기존 FK CASCADE를 유지하면서 DatasetService가 활성 이미지 DELETE 이력을 먼저 남깁니다. 이력에는 부모 FK가 없어 삭제 이후에도 스냅샷을 보존합니다. 일반/수정 업로드 권한은 후속 ADR-040에서 upload·update로 분리했습니다.

프런트는 같은 업로드 모달에 수정 모드 제목·경고만 추가합니다. 썸네일 또는 원본명을 클릭하면 원본 확인 모달을 열고 인증된 content API 응답을 표시합니다. 모달 종료 시 요청을 취소하고 object URL을 해제합니다. 이력 탐색·복구·개별 이미지 삭제 UI는 추가하지 않았습니다. 아래 원본 조회 미구현·일반 업로드 전용 설명은 이전 단계 기록입니다.

## 데이터셋 이미지 저장 — 2026-11-12

dataset 모듈의 DatasetImageController는 multipart HTTP 경계만 처리하고 DatasetImageService가 권한·원본명 중복·콘텐츠 검증·파일 저장과 DB 등록을 담당합니다. MyBatis DAO는 app V18의 dataset_image를 사용합니다. 로컬 파일의 UUID 상대 경로와 사용자 표시용 원본명을 분리하며 저장·업로드 일반 설정은 application.yaml에 직접 작성합니다. 실제 INSERT에도 데이터셋 관리 범위를 확인하고 DB 실패 시 파일을 정리합니다. 목록은 기존 데이터셋 읽기 범위를 재사용합니다. [ADR-036](../decisions/ADR-036-dataset-image-upload.md), [API](../api/api.md#데이터셋-이미지-업로드), [테이블](../db-schema/tables/dataset/dataset-image.md)을 따릅니다.

2026-11-13: [ADR-038](../decisions/ADR-038-image-thumbnails.md)에 따라 업로드 서비스에서 이미지를 한 번 디코딩하고 PNG 썸네일을 동기 생성합니다. 원본·썸네일은 같은 루트에 별도 저장하고 V19의 thumbnail_path로 연결합니다. 실패 롤백 시 두 파일을 정리합니다. 썸네일 조회는 기존 데이터셋 읽기 권한·공간 범위를 재사용합니다.

이미지 업로드 UI는 한 차례 취소 후 2026-11-13 사용자 후속 요청으로 재개했습니다. 이미지 목록 독립 페이지·인증된 썸네일·데이터셋 행 우클릭 진입과 업로드 모달을 제공합니다. 프런트는 여러 파일을 기존 단건 API에 순차 전송하고 결과를 모달에 표시합니다. 백엔드 단건 업로드·메타데이터 목록·썸네일 조회를 제공하며 원본 다운로드·파일 삭제·배치·외부 저장소 추상화는 추가하지 않았습니다. 데이터셋 삭제는 DB 이미지 메타데이터를 함께 제거하지만 실제 파일 정리는 후속입니다.

## 데이터셋 삭제 경계 — 2026-11-11

DELETE API는 dataset 서비스의 `@PreAuthorize`에서 dataset:item:delete와 실제 공간 범위를 AND로 검사합니다. 활성 공간·ACTIVE 멤버십을 필수로 하고 OWNER·공간 ADMIN·데이터셋 생성자 중 하나를 허용합니다. MyBatis의 공통 SQL 조건을 사전 판정과 조건부 DELETE에 함께 적용합니다. 새 권한 검사 계층·UI·이미지 처리·배치는 추가하지 않았습니다. [ADR-035](../decisions/ADR-035-dataset-deletion-authorization.md)와 [API](../api/api.md#데이터셋-삭제)가 현재 기준입니다. 아래 삭제 미구현 설명은 이전 단계 이력입니다.

## 현재: 공간별 독립 데이터셋 — 2026-11-11

[ADR-034](../decisions/ADR-034-independent-dataset-creation.md)에 따라 다중 선택은 공간별 별도 ID의 독립 데이터셋 생성입니다. dataset.workspace_id 단일 FK와 한 트랜잭션의 다건 INSERT를 사용하고 다대다 연결·목록 그룹화는 제거했습니다. 목록은 활성 멤버십·공간과 단일 FK를 결합합니다. 생성 응답은 각 workspaceId의 데이터셋 배열이며 목록은 workspaceId·workspaceName을 반환합니다. local 미귀속 과거 데이터만 V17에서 첫 번째 공통 공간으로 배정합니다. 아래 다중 공간 공유 구조는 이전 이력입니다.

## 데이터셋 목록·다중 공간 생성 — 2026-11-11

`workspace` 모듈은 현재 사용자의 활성 가입 공간 조회를 제공하고 `dataset` 모듈은 기능 권한을 명시한 서비스에서 목록·생성을 처리합니다. 생성의 공간 범위 검사는 workspace 서비스의 `isMemberOfAll`을 재사용하며 다른 모듈 DAO를 직접 호출하지 않습니다. 저장은 dataset·dataset_workspace를 하나의 app 트랜잭션으로 수행합니다. 목록 SQL은 활성 공간·멤버십을 결합하고 서비스가 동일 dataset_id의 행을 묶어 접근 가능한 공간 정보만 반환합니다. 계약과 이관은 [ADR-033](../decisions/ADR-033-dataset-multiple-workspaces.md), [API](../api/api.md#데이터셋-목록)를 따릅니다. 아래 단일 공간·생성 전용 설명은 이전 단계 이력입니다.

프런트는 `/datasets` 목록과 `/datasets/new` 생성 페이지를 제공합니다. 생성의 native details 드롭다운에 체크박스를 두어 여러 공간을 선택하며, 서버가 모든 선택 공간의 멤버십을 재확인합니다. 공간 관리 화면과 데이터셋 상세·수정·삭제는 아직 없습니다.

## local H2 콘솔 — 2026-11-11

`spring-boot-h2console` 모듈과 기존 local YAML로 `/h2-console`을 제공합니다. local 전용 우선 보안 체인은 `PathRequest.toH2Console()`에만 적용하고 SAMEORIGIN 프레임을 허용합니다. 일반 API 보안 체인과 서비스 권한 검사는 유지합니다. 접속·검증 내역은 [운영 문서](../operations/deployment.md#local-h2-웹-콘솔--2026-11-11)를 따릅니다.

## 워크스페이스 스키마 기반 — 2026-11-11

app V10에 workspace·workspace_member와 dataset의 전환용 nullable workspace_id FK를 추가했습니다. local seed는 admin을 소유자·ACTIVE ADMIN 멤버로 하는 공통 워크스페이스를 준비합니다. 정의와 적용 범위는 [테이블 문서](../db-schema/tables/workspace/README.md)와 [ADR-032](../decisions/ADR-032-workspace-data-boundary.md)를 따릅니다. 실제 DB 적용·관리 화면·가입 승인·데이터셋 공간별 접근 검사는 아직 수행·구현하지 않았습니다. 기존 생성 API는 계속 공간 없이 저장하므로 공간 격리가 이미 적용된 상태가 아닙니다.

## 권한 검사 경계 변경 — 2026-11-09 확정

다중 권한 업무는 별도 상위 서비스 빈이 각 보호 서비스를 생성자 주입받아 호출합니다. 같은 객체 내부 호출로 프록시를 우회하지 않습니다. [작성 가이드라인](../plans/authorization-design-proposal.md#다중-권한-서비스-작성-가이드라인)을 따릅니다.

제한이 필요한 서비스 메서드에만 `@PreAuthorize`를 적용하며 모든 서비스에 강제하지 않습니다. 컨트롤러 퍼미션 체크는 완전히 제거하고 앞으로도 추가하지 않습니다. 서비스는 단일 계층으로 유지하며 여러 서비스 조합은 필요한 경우 업무별 상위 서비스에서 호출합니다. 서비스 Method Security 전환을 구현했으며 기존 관리 API의 필요 권한과 401·403·500 오류 계약은 유지합니다.

[ADR-026](../decisions/ADR-026-service-permission-boundary.md)에 따라 서비스 권한 검사를 구현했습니다. 이전 컨트롤러 권한 선언 의무·선언 누락 기본 거부·서비스 경계 보류 방침은 대체되었습니다. 비동기 인증 전달은 별도 보류 상태입니다.

상태: 초안 기준선  
갱신일: 2026-11-09

## 개요

단일 저장소 안에 독립 실행 가능한 웹 클라이언트와 REST API를 둡니다. 인증과 데이터셋 생성 업무를 구현했으며 목록·상세·이미지 업무는 후속 작업입니다.

```text
브라우저 :4173 (정적 미리보기) 또는 :5173 (개발 서버)
    └── /api/* → Vite 프록시 → Spring Boot :8080
                               └── /api/health
```

## 구성 요소

- `frontend/`: 화면과 API 호출 모듈. 개발 및 정적 미리보기 중 `/api` 요청은 Vite 프록시를 통해 백엔드로 전달합니다.
- `backend/`: Java 21, Spring Boot 4, MVC 기반 API. 하나의 애플리케이션과 배포 단위를 유지하는 모듈러 모놀리스입니다. 공통 기반 코드는 `foundation`, 업무 기능은 `auth`, `dataset` 기능 모듈로 구성합니다.
- `doc/`: 제품 설계, 현재 아키텍처·API 계약, 기능 구현 단계 및 의사결정 기록.

## 로컬 실행 경계

- 웹 앱 기본 주소: `http://localhost:5173`
- 정적 미리보기 기본 주소: `http://localhost:4173`
- API 기본 주소: `http://localhost:8080`
- Vite 개발 서버와 미리보기 서버는 `/api` 요청을 `bin/local.settings.ps1`의 `BackendPort`로 전달합니다(기본값 8080).
- 정적 미리보기에서도 `/api` 요청을 같은 백엔드로 전달합니다.
- 브라우저에서 직접 API를 호출할 때 허용할 출처: 쉼표로 구분한 `app.cors.allowed-origin`. local 기본값은 `http://localhost:5173`, `http://localhost:4173`, `http://127.0.0.1:5173`, `http://127.0.0.1:4173`이며 그 외 프로필의 공통 기본값은 `http://localhost:5173`입니다.

백엔드는 `application.yaml` 및 프로파일별 YAML에서 데이터소스 설정을 가져오며 HikariCP와 MyBatis XML을 사용합니다. 신규 업무 기본 데이터소스는 `app`이며 `datasource.app` 아래에서 설정합니다. 기존 `catalog`·`archive` 데이터소스와 foundation DAO는 호환성을 위해 유지합니다. MyBatis 설정은 `MyBatisConfigurationProperties`를 통해 세션 팩토리에 전달합니다. 기본 프로파일은 `local`이고 dev/prod는 `spring.config.additional-location`에서 DB 설정을 읽습니다. 프로파일별 Logback 설정은 `backend/src/main/resources/config/logger/`에 둡니다.

프로파일별 로그 설정은 `backend/src/main/resources/config/logger/logback-{profile}.xml`에 두고 각 프로파일의 `logging.config`에서 classpath 경로로 참조합니다. 세부 로그 정책은 운영 요구에 따라 조정합니다.

신규 기능은 `appDataSource`, `appSqlSessionFactory`, `appSqlSessionTemplate`, `appTransactionManager`를 사용합니다. legacy foundation probe는 기존 `catalog`·`archive` 전용 DAO와 세션 구성으로 남아 있습니다. 데이터소스별로 `@Qualifier`를 명시하고, 여러 DB에 걸친 트랜잭션은 구성하지 않습니다. 상세 설계는 [ADR-010](../decisions/ADR-010-app-datasource.md)을 따릅니다.

## 설정 관리 원칙

local/test는 `app`과 별도 H2 파일을 사용하는 `audit` 데이터소스를 구성합니다. `DatabaseMigrationConfiguration`이 각 데이터소스를 해당 클래스패스 SQL 위치 목록에 연결합니다. local/test에서 활성화되며 최종 위치 목록이 빈 DB는 적용을 건너뜁니다. [설정 방법](../operations/database-migration.md) [ADR-018](../decisions/ADR-018-per-datasource-migrations.md)

Spring 초기화 전 필요한 런타임 설정은 클래스패스 `config/runtime/` 바로 아래의 주제별 UTF-8 `.properties` 파일과 중앙 로더로 관리합니다. `foundation.config`의 `RuntimeSettingsLoader`가 파일을 읽고 불변 `RuntimeSettings`를 `RuntimeConfig`의 정적 필드 초기화 시 생성해 정적 `settings()`로 제공합니다. `main()`의 초기화 호출은 사용하지 않습니다. 실제 설정 항목은 아직 없어 현재 설정 객체는 필드 없는 record입니다. 새 항목은 명시적 필드와 중앙 로더 매핑을 함께 추가합니다. 상세 설계는 [ADR-014](../decisions/ADR-014-static-runtime-settings.md)를 따릅니다.

백엔드의 DB 외 일반 설정은 application.yaml에 직접 작성하고 프로파일 차이만 application-{profile}.yaml에서 재정의합니다. DB 접속 설정은 기존 YAML import를 유지합니다. 프로젝트 설정에 환경 변수 사용을 금지하며 비밀값은 저장소 밖의 YAML을 additional-location으로 읽습니다. [ADR-037](../decisions/ADR-037-application-yaml-settings.md)이 ADR-013의 일반 설정 주제별 import 방침을 대체합니다.

현재 배포 설정은 [배포 및 서버 설정 운영](../operations/deployment.md)을 따릅니다.

## 확장 규칙

- 모든 프로젝트 테이블은 [공통 스키마 생성 규칙](../db-schema/schema-rules.md)과 [ADR-028](../decisions/ADR-028-common-audit-columns.md)에 따라 생성일·수정일·생성자·수정자를 저장합니다. 시스템 작업자 ID는 문자열 `'0'`이며 일반 사용자 아이디로 예약합니다. 모델은 `OffsetDateTime`과 `String`을 사용하고 실제 SQL에서 수정 정보를 갱신합니다.

- 컨트롤러는 HTTP 요청/응답에 집중하고, 업무 규칙은 서비스 계층으로 둡니다.
- 업무 모듈 내부의 Java 패키지는 `controller`, `service`, `dao`, `domain` 역할로 나눕니다. DAO 계약 인터페이스는 모듈 `dao` 바로 아래에 두고 구현체는 `dao.impl`에 둡니다. `domain`에는 업무 모델, 값 객체, 도메인 규칙과 도메인 업무에 필요한 컴포넌트를 배치하며, 데이터 접근 세부사항은 두지 않습니다.
- 공통 기반 코드는 `com.imageaiplatform.foundation` 아래 역할별 하위 패키지에 둡니다. 현재 설정은 `foundation.config`, 상태 확인은 `foundation.controller`, 기반 DAO 계약 및 구현은 `foundation.dao`와 `foundation.dao.impl`에 있습니다.
- API 입력/출력은 명시적인 DTO로 정의하고 내부 도메인 모델을 그대로 노출하지 않습니다.
- 새 외부 의존성과 신뢰 경계는 관련 설계 문서 및 ADR에 기록합니다.

## 모듈 경계

- 업무 기능 모듈은 `com.imageaiplatform.auth`(인증·권한)과 `com.imageaiplatform.dataset`(이미지 데이터셋)입니다. 각 모듈 안에서 `controller`, `service`, `dao`, `domain` 역할을 나눕니다.
- DAO 계약은 모듈의 `dao` 바로 아래, 구현은 `dao.impl` 아래에 둡니다. 도메인 모델과 업무 규칙은 해당 모듈의 `domain`에 둡니다.
- 모듈 간 업무 호출은 상대 모듈의 서비스 경계를 사용합니다. 다른 모듈의 DAO, 구현 세부사항 또는 도메인 객체를 직접 참조하지 않습니다. HTTP DTO와 모듈 내부 모델을 분리합니다.
- 애플리케이션 진입점은 `com.imageaiplatform.Application`에 둡니다. 공통 설정·헬스체크·기반 DAO는 `foundation`이 소유하며, 업무 책임은 각 기능 모듈이 소유합니다.
- 현재는 Java 패키지 경계만 사용합니다. Maven 서브모듈이나 별도 배포 단위는 도입하지 않습니다.

## 인증

[ADR-072](../decisions/ADR-072-user-preferences.md)에 따라 개인 설정은 app DB에서 계정별로 관리합니다. AuthService가 활성 계정을 확인하고 인증 주체의 내부 키로 AuthUserDao를 호출합니다. 프런트는 로그인 후 공통 레이아웃에서 테마를 조회하고 로그인 화면에만 브라우저 캐시를 사용합니다.

[ADR-070](../decisions/ADR-070-fixed-refresh-session.md)에 따라 액세스 JWT 검증은 무상태로 유지하고 갱신 세션은 app DB에 둡니다. AuthService는 app 트랜잭션 안에서 MyBatisRefreshTokenDao의 조건부 갱신과 활성 계정 확인을 처리합니다. 브라우저는 탭별 세션 ID와 액세스 토큰을 저장하고 리프레시 토큰은 HttpOnly 쿠키로 전송합니다.

사용자 식별은 user_key(변경 불가 내부 키), user_id(로그인 아이디), username(실명)으로 분리합니다. 로그인은 userId 요청으로 계정을 찾고 JWT sub에는 user_key를 넣습니다. 서비스 권한 판정·역할 연결·생성자·수정자는 내부 키만 사용합니다. 헤더는 서버 응답의 로그인 아이디와 존재하는 실명을 표시하고 이전 username 전용 탭 세션은 제거합니다. [ADR-031](../decisions/ADR-031-user-identity-fields.md)을 따릅니다.

프런트는 유효한 탭 세션이 없으면 로그인 화면을 표시합니다. 로그인 토큰·만료 시각·아이디는 sessionStorage에 보관하고 헤더에 아이디와 로그아웃을 표시합니다. 로그인 후 기본 시작 화면과 React 코드로 구성한 데이터셋 > 데이터셋 생성 메뉴를 제공합니다. `/datasets/new`에서 POST /api/datasets로 저장하고 생성 결과를 표시합니다. 일반 링크로 이동하고 기존 내비게이션 조회 API·DB 메뉴 트리는 사용하지 않습니다.

데이터셋 생성은 서비스의 `@PreAuthorize`에서 활성 계정을 확인합니다. app 전용 DAO와 트랜잭션을 사용하며 서버가 데이터셋 UUID·내부 user_key 작업자·동일 생성/수정 타임스탬프를 기록합니다. 생성자와 소유권은 구분하며 소유·공유·조회 정책은 아직 미정입니다. [ADR-030](../decisions/ADR-030-dataset-creation-contract.md)의 작업자 기준은 ADR-031이 대체합니다.

- 인증 모듈은 Spring Security 무상태 필터 체인과 JWT access token을 사용합니다. 로그인은 아이디·BCrypt 비밀번호 해시를 확인하고 HS256 JWT를 발급합니다.
- 계정 조회는 `app` 데이터소스의 `auth_user` 테이블을 사용합니다. local/test는 YAML의 비운영 전용 키를 쓰고 dev/prod는 외부 YAML의 `app.auth.jwt.secret`에서 읽습니다. 기본 유효기간은 15분입니다.
- JWT 필터가 인증을 등록하고 `@EnableMethodSecurity`로 활성화한 서비스 메서드의 `@PreAuthorize`가 필요한 권한을 확인합니다. 컨트롤러 정책 어노테이션·MVC 인가 인터셉터는 제거했습니다. URL은 필터 체인에서 통과시키며 선언 없는 서비스나 미등록 경로를 정책 누락으로 일괄 거부하지 않습니다. 상세 HTTP 계약은 [API 계약](../api/api.md)을 참고합니다.
- `AuthorizationService`는 실제 사용자 DAO와 `MyBatisEffectivePermissionDao`를 통해 계정 상태와 명시 권한을 확인합니다. 서비스의 `@PreAuthorize`에서 `hasPermission`을 호출해 현재 SecurityContext의 인증 주체·활성 계정·명시 권한을 확인합니다. 공통 스키마는 역할·사용자 권한 할당을 생성하지 않습니다. local 프로파일만 별도 app seed로 admin 계정·admin 역할·모든 기존 권한 연결을 준비하며 UI 전용 권한은 app 공통 seed에서 제거합니다. [ADR-022](../decisions/ADR-022-local-app-seed.md)를 따릅니다. 정책과 후속 작업은 [권한 설계 제안](../plans/authorization-design-proposal.md)을 참고합니다.

## DB 테이블 정의

DB 테이블은 `doc/db-schema/tables/` 아래 업무 그룹별 정의서로 관리합니다. 현재 테이블 정의는 [정의서 색인](../db-schema/tables/README.md)을 참고합니다.

## 화면·메뉴

기존 ui 모듈의 API·서비스·DAO·도메인·매퍼를 제거했습니다. V3 이력은 유지하고 V4에서 UI 테이블을 삭제합니다. UI 전용 권한은 공통 seed에서 정리하며 local seed는 관리자 계정·역할·현재 권한 연결만 유지합니다. [ADR-027](../decisions/ADR-027-remove-ui-module.md)을 따릅니다.

## 데이터셋 관리의 파일 유형 분리 — 2026-11-13

폴더 업로드(ADR-046)는 기존 단건 API를 사용하며 선택 multipart relativePath를 공통 도메인 UploadFilename에서 검증·정규화해 original_filename에 저장합니다. 폴더 엔티티나 물리 폴더 계층은 추가하지 않습니다. 유형별 서비스는 기존 권한·내용 처리·버전 관리 경계를 유지합니다.

현재 페이지는 DatasetManagePage이며 /datasets/manage에서 이미지 파일·데이터 파일 탭을 제공합니다. 기존 /datasets/images도 같은 페이지로 연결합니다. DatasetUploadModal과 목록 동작을 함께 사용하고 api/datasetEntries.ts에서 두 API의 imageId/fileId를 화면용 entryId로 변환합니다. 이미지 전용 썸네일·상세 조회와 데이터 파일 다운로드는 각각 유지합니다. 별도 공통 그리드 프레임워크나 의존성은 추가하지 않았습니다.

데이터 파일은 DatasetFileController → DatasetFileService → DatasetFileDao/MyBatisDatasetFileDao와 별도 mapper·dataset_file/history로 관리합니다. 이미지 모델·저장소·권한을 합치지 않습니다. 데이터 파일은 원본 바이너리 보관과 메타데이터 수명 주기를 담당하고 내용 파싱·분석 파이프라인은 담당하지 않습니다. 권한과 HTTP 상세는 [API](../api/api.md#데이터-파일-api--2026-11-13), 채택 근거는 [ADR-043](../decisions/ADR-043-dataset-file-tabs.md)을 따릅니다.

후속 [ADR-044](../decisions/ADR-044-data-file-binary-upload.md)에 따라 데이터 파일은 이미지도 허용하며 확장자·내용을 판별하지 않습니다. 데이터 파일 경로에서는 이미지 처리·썸네일 생성을 수행하지 않습니다.

## 스테이지 정의 모듈 — 2026-11-30

React Flow 12의 `/stages/image-processing` 이미지 처리 편집기가 라이브러리 객체와 독립적인 JSON 정의를 전송합니다. stage 패키지의 StageController → StageService → StageDao/MyBatisStageDao → app DB로 저장합니다. 프로세서 카탈로그 4개와 스테이지 정의 7개 테이블은 V33이며 상위 파이프라인·실행기는 후속입니다. 도메인 record는 StageDefinition(전송 구조), StageRows(관계형 행)로 구분합니다.

Method Security가 기능 권한, 서비스가 공간 멤버십·관리 범위와 그래프를 검사합니다. 버전 잠금·revision으로 작성본 충돌을 차단하고 연결·노드·포트를 트랜잭션으로 교체합니다. 공개된 스테이지 정의와 참조하는 공개 프로세서 버전은 고정합니다. GET도 버전 행을 잠근 상태에서 구성 행을 읽어 저장 중의 서로 다른 그래프를 섞지 않습니다. 상세는 [ADR-057](../decisions/ADR-057-stage-flow-persistence.md), [API](../api/api.md#스테이지-정의-편집--2026-11-30)를 따릅니다.

## 상위 파이프라인 정의 모듈 — 2026-11-30

`pipeline` 패키지의 PipelineController → PipelineService → PipelineDao/MyBatisPipelineDao가 app DB의 V34 7개 테이블에 정의를 저장합니다. React Flow `/pipelines` 페이지는 공개된 스테이지 버전을 선택하며 외부 포트만 연결합니다. 참조 버전은 고정하고 내부 프로세서 설정은 변경하지 않습니다. 단계별 실행기·재귀 그룹·공통 그래프 프레임워크를 추가하지 않았습니다.

버전 행 잠금·revision·트랜잭션 교체·공개 불변과 공간 접근 검사를 적용합니다. 조회도 버전 행을 잠가 교체 중인 그래프가 섞이지 않게 합니다. 스테이지 외부 입력의 필수 여부는 하위 바인딩의 필수 프로세서 포트에서 파생합니다. 결정은 [ADR-058](../decisions/ADR-058-pipeline-definition-persistence.md), 계약은 [API](../api/api.md#파이프라인-정의-편집--2026-11-30), 스키마는 [정의서](../db-schema/tables/pipeline/README.md)를 따릅니다.

## 스테이지 실행 엔진 — 2026-12-01

### GPU 실행과 복구 — 2026-12-24

애플리케이션 기동 시 `JavaInstanceRegistry`가 JVM별 UUID와 프로세스 식별 정보를 app DB에 등록합니다. `GpuDeviceRegistry`는 장치 UUID별로 별도 트랜잭션에서 한 번 등록하며 동일 장치의 기존 운영 설정을 유지합니다. `GpuLeaseDao`가 인스턴스·장치·임대의 저장과 행 잠금 조회를 담당합니다. [저장 구조](../db-schema/tables/stage/README.md)는 한 시도에 최대 한 건의 임대를 허용합니다. 장치별 동시 임대 수는 승인 정책에서 정합니다.

실행 계획은 등록 시 고정한 `processor_version.gpu_required`를 읽습니다. `GpuLeaseService`는 대기 기한을 고정하고 트랜잭션 밖에서 장치를 조회합니다. 상위 실행·프로세서·JVM·GPU 순으로 잠근 뒤 프로세서 선점과 시도·입력 연결·총 메모리 임대를 한 번에 커밋합니다. 현재 초기 정책은 미반납 임대가 있는 장치를 건너뜁니다. `GpuExecutionService`는 STARTING을 커밋한 후 입력 복사와 요청 파일 생성을 수행합니다. 실제 시작 승인은 원 요청자 권한과 기한을 재확인하고 그룹 UUID와 RUNNING 상태를 함께 저장합니다.

HTTP 접수는 202와 실행 ID를 반환합니다. 프로세서 풀은 입력 준비와 결과 확정을 담당하고 GPU 풀은 Supervisor 실행을 감시합니다. RUNNING 커밋 후 OS 그룹을 시작하며 종료 증거를 확인한 뒤 임대 반납과 FINALIZING 전이를 함께 커밋합니다. 보호 파일은 잠금 전에 게시하고 출력 연결과 성공 상태는 한 트랜잭션으로 확정합니다.

`GpuRecoveryScheduler`는 같은 호스트의 임대와 종료 증거를 조사합니다. 이전 JVM의 종료가 확인되면 V52 스테이지 소유권을 인계받아 확정된 노드 출력으로 DAG를 재구성합니다. 학습·추론은 PREPARING 선점과 확정 입력을 저장하고 스테이지 접수와 업무 연결을 함께 커밋합니다. [ADR-112](../decisions/ADR-112-stage-execution-ownership.md)의 제약을 따릅니다.

### CPU 실행 경로

StageExecutionController → StageExecutionService가 공개 스테이지를 접수합니다. PythonScriptRunner는 CPU 시도의 자식 프로세스와 JSON 계약을 담당합니다. CPU 전용 시도의 JVM 장애 복구는 지원하지 않습니다.

업무 트랜잭션은 [ADR-131](../decisions/ADR-131-declarative-transactions.md)에 따라 서비스의 `@Transactional`에 사용할 매니저를 명시합니다. 스테이지 실행 진입에서 외부 app 트랜잭션은 `NOT_SUPPORTED`로 중단합니다. 접수, GPU 임대와 상태 전이, 출력 확정은 각각 별도 서비스에서 짧게 처리합니다. Python·Docker 실행과 종료 대기 중에는 DB 트랜잭션을 유지하지 않습니다. 업무 API가 데이터셋 버전을 아티팩트로 준비하고 Python에는 검증한 원본 경로를 전달합니다.

파이프라인과 스테이지를 연결하는 경우 같은 트랜잭션에서 실행과 연결을 저장합니다. 비동기 스테이지는 `@TransactionalEventListener(AFTER_COMMIT)`에서 제출합니다. 복구 시에는 작업 예약이 거절되면 소유권 변경도 롤백할 수 있도록 작업자를 먼저 확보하고, 소유권 커밋 뒤에만 실행을 재개합니다. 데이터셋과 아티팩트 저장 중 새로 만든 파일은 `AFTER_ROLLBACK`에서 정리합니다.

현재 요청 스레드가 기존 SecurityContext를 사용하므로 비동기 업무 실행기로 인증 정보를 위임하지 않습니다. 로그를 읽는 두 IO 스레드는 인증·DB·업무 서비스를 사용하지 않습니다. 각 시도의 전체 출력·성공과 스테이지 전체 최종 출력을 별도 원자적 확정으로 구분합니다. [ADR-059](../decisions/ADR-059-stage-execution-engine.md), [API](../api/api.md#스테이지-실행--2026-12-01)를 따릅니다. 상위 파이프라인 실행·일반 프로비넌스 모듈·취소·재시작 복구는 후속입니다.

## 스테이지 내부 병렬 실행 — 2026-12-02

스테이지 전체는 할당된 서버 한 대가 실행합니다. StageExecutionService가 StageExecutionCoordinator에 고정 DAG와 프로세서 작업 함수를 넘기고, 조정자가 직접 선행 완료·후속 제출을 관리합니다. 서버 전체 공유 고정 풀과 실행별 완료 큐를 사용하며 조정자 스레드만 의존 카운터·결과 맵을 변경합니다. 각 작업은 출력 확정 트랜잭션이 끝난 후 완료됩니다.

요청 스레드에서 풀 스레드로 DelegatingSecurityContextCallable을 사용해 인증만 명시적으로 전달합니다. DB 트랜잭션은 각 스레드에서 독립적으로 시작합니다. 로그 IO 스레드는 기존처럼 인증·업무 서비스를 사용하지 않습니다. 첫 실패 이후 미제출 작업은 건너뛰고 이미 제출된 형제의 종료를 기다린 뒤 실행을 최종 실패로 확정합니다. 별도 조정 서버·리더 선출·분산 할당은 없습니다. [ADR-060](../decisions/ADR-060-local-stage-parallel-coordinator.md)을 따릅니다.

## 프로세서 모듈 매니페스트 — 2026-12-04

[ADR-128](../decisions/ADR-128-plugin-root.md)에 따라 등록과 Native·Docker 실행은 동일한 경로 해석을 사용합니다. `app.stage-execution.plugin-root` 아래에서 DB의 `processor_version.code_ref` 상대경로로 버전 디렉터리를 찾습니다. Docker는 해당 디렉터리만 /plugin에 읽기 전용으로 연결합니다.

ProcessorManifestController → ProcessorManifestService → ProcessorManifestReader/ProcessorManifestDao가 서버 배포 폴더의 최상위 manifest.yaml을 명시적으로 등록합니다. 기존 SnakeYAML SafeConstructor를 사용하며 자동 스캔·업로드·실행 시 동기화는 추가하지 않습니다. 공간 행 잠금 아래 계열과 버전·입출력·기본값을 한 app 트랜잭션으로 저장합니다.

V36의 processor.family_id는 패키지 계열, processor_version.module_id/module_version은 버전별 모듈 ID와 배포 버전입니다. 기존 UUID와 version_no는 유지합니다. 실제 실행은 DB의 runtime_ref를 기준으로 서버 YAML의 executable을 선택하며 매니페스트 힌트로 대체하지 않습니다. 등록 이후 파일 변경이 기존 DB 실행 정의를 덮어쓰지 않습니다. 상세는 [ADR-061](../decisions/ADR-061-processor-module-manifest.md), [API](../api/api.md#프로세서-매니페스트-등록--2026-12-04)를 따릅니다.

## Python 공통 실행기 — 2026-12-04

현재 실행 계약은 2입니다. PythonScriptRunner는 JAR 리소스의 plugin_runner.py를 시도 작업 폴더에 배치하고 DB runtime_ref에 매핑된 Python으로 실행합니다. 공통 실행기는 DB 포트 정의가 포함된 요청 JSON을 읽고 포트별 파일 리스트를 run의 첫 인자로 넘깁니다. 플러그인은 JSON 처리 없이 기본 타입만 사용하며 입출력은 [공통 실행 계약](../plans/backend/python-plugin-stage-design.md#파이썬-공통-실행-계약-2)을 따릅니다. 출력 키·리스트·필수 파일·경로를 검사하고 결과 JSON을 저장합니다. Java도 저장 전에 검증하며 기존 트랜잭션·조정자·시간 제한을 유지합니다.

manifest.yaml의 출력 required는 기존 constraints_json.required에 저장하므로 추가 DB migration은 없습니다. 빈 선택 출력은 아티팩트 생성과 출력 행 기록을 생략하며 다음 선택 입력은 빈 목록으로 받습니다. local seed에는 Pillow 이미지 회전과 분류 학습·추론·평가 샘플이 있습니다. [ADR-062](../decisions/ADR-062-common-python-plugin-runner.md).

## 모델 학습 업무 화면 — 2026-12-28

/model-training은 학습 이력, 새 학습, 학습 파이프라인 만들기 탭과 별도 실행 상세를 제공합니다. 새 학습은 공개된 파이프라인 버전, 실행 이름, 장치와 포트별 원본을 모델 학습 접수 API로 전송합니다. 접수 후 이력에서 진행 상태를 3초마다 갱신합니다.

학습 파이프라인 만들기는 파이프라인 편집기와 /api/pipelines API를 재사용합니다. images·labels 입력과 model 출력을 유지하면서 여러 스테이지를 연결하고 버전별로 저장·공개합니다. 실행 버전은 접수한 pipelineVersionId로 고정합니다.

ModelTrainingController → ModelTrainingService → ModelTrainingDao/MyBatis 구현은 V39의 업무 실행 이력을 관리합니다. 접수 트랜잭션은 REPEATABLE_READ로 원본 이미지 목록과 라벨 정의·매핑·속성을 읽고 기존 ArtifactService로 라벨 입력 복사본을 확정합니다. 원래 라벨의 덮어쓰기와 학습 입력을 분리합니다. V63부터 model_training_run_input에 포트별 원본과 준비된 ID를 보존합니다. 데이터셋은 준비 단계에서 변환하고 기존 아티팩트는 ID를 재사용합니다. 이전 stageVersionId 방식에서만 학습 그래프를 자동 구성합니다. PipelineExecutionService가 각 포트의 아티팩트를 바인딩하고 StageExecutionService를 통해 실행합니다. 학습 상태와 최종 산출물은 pipeline_run 및 pipeline_run_output을 기준으로 조회합니다. 종류를 지정한 이미지 입력은 원본 상대 경로를 유지해 매핑 파일과 대응합니다.

app.training.max-concurrent-runs 기본 2개의 전용 실행 풀에 요청자의 인증 컨텍스트를 전달합니다. 이 풀과 기존 프로세서 풀은 별도입니다. 큐는 JVM 메모리에 있으며 상태·입력 복사본은 DB·스토리지에 저장합니다. 재기동 시 접수 전 입력 준비와 접수 후 파이프라인 실행을 구분해 복구합니다. [ADR-129](../decisions/ADR-129-training-pipeline.md).

## 모델 추론 실행

새 추론은 공개 버전과 장치 정책, 포트별 입력을 저장한다. 기존 입력 준비 서비스가 원본을 아티팩트로 확정하고 PipelineExecutionService.startLinked로 파이프라인 접수와 추론 이력 연결을 함께 커밋한다. PipelineChanged 커밋 후 이벤트로 종료 상태를 반영하고 누락 시 복구 스케줄러가 보완한다. 기존 단일 스테이지 API도 유지한다. [ADR-136](../decisions/ADR-136-inference-pipeline.md)을 따른다.

## 실제 이미지 분류 · 2026-12-15

학습·추론·독립 평가를 별도 Python 모듈/스테이지로 제공한다. 학습의 model 출력은 기존 아티팩트로 보관하고 모델 카탈로그는 기존 실행 관계의 조회로 구성한다. 신규 DB 엔티티나 별도 실행 서버를 추가하지 않았다. JSON 모델이 클래스·전처리·계수·분할·지표를 보존한다.

LabelArtifactService는 학습/평가의 라벨 스냅샷과 이미지 체크섬을 생성한다. InferenceResultService는 완료된 표준 결과 아티팩트를 접수 입력의 원본 이미지와 연결하고 동일 공간/권한 경계 안에서 제공한다. 프런트는 분류 결과 표·이미지 상세 모달·지표를 표시하며 기존 실행엔진과 파일·로그 다운로드를 유지한다. [ADR-069](../decisions/ADR-069-image-classification-workflow.md)을 따른다.

## 파이프라인 실행 — 2026-12-30

[실행 컨텍스트](../plans/backend/pipeline-stage-dispatch.md)는 공개 버전과 실행별 DB 행으로 구성합니다. 상위 정책과 입력은 PipelineExecutionContext에 담고, 정상 접수와 복구가 동일한 경로로 StageContext와 ProcessorContext를 재구성합니다.

[ADR-139](../decisions/ADR-139-processor-device-policy.md)에 따라 CPU 전용 파이프라인은 모든 프로세서를 CPU로 실행합니다. 그 외에는 GPU를 요청한 프로세서만 임대를 받습니다. 서버는 장치에 따라 플러그인 매개변수를 바꾸지 않으며 복구할 때 저장된 장치와 매개변수를 재사용합니다.

[ADR-134](../decisions/ADR-134-pipeline-events.md)에 따라 접수와 스테이지 종료가 커밋되면 Spring 이벤트 리스너가 실행 조율 풀에 작업을 제출합니다. PipelineRunService는 상위 실행 행을 잠그고 확정된 그래프와 스테이지 이력을 대조합니다. 준비된 스테이지를 접수하고 커밋 후 실행합니다. 학습 이력도 변경 이벤트로 동기화합니다. 복구 스케줄러는 진행이나 종료 반영이 필요한 후보만 다시 처리합니다. 저장 구조는 [테이블 정의](../db-schema/tables/pipeline/pipeline-execution.md)를 따릅니다.

[ADR-138](../decisions/ADR-138-pipeline-failure.md)에 따라 PipelineExecutionService는 일시적인 DB 장애만 복구 대상으로 유지합니다. 스테이지 접수 오류로 진행 트랜잭션이 롤백되면 PipelineRunService의 별도 트랜잭션에서 실행 상태를 재검사하고 실패 사유를 기록합니다. 학습과 추론은 종료 이벤트를 통해 같은 사유를 전달받습니다.

## GPU 할당

[ADR-135](../decisions/ADR-135-gpu-allocation-queue.md)에 따라 JVM별 단일 소비자가 FIFO 큐에서 신규 요청과 복구된 대기 요청을 처리합니다. 가용 장치가 없으면 작업별 반복 조회를 중단하고 임대 반납 커밋 또는 복구 스케줄러의 가용 신호를 기다립니다. [장치 선택과 임대 승인](../plans/backend/gpu-lease-design.md#b-gpu별-단일-임대-승인)은 DB에서 처리합니다. 준비와 결과 확정은 프로세서 풀, 실행과 감시는 GPU 풀이 담당합니다.

## GPU 스테이지 재개

[ADR-120](../decisions/ADR-120-gpu-monitor-recovery.md)에 따라 복구 작업 제출과 소유권 변경을 함께 처리하고 커밋 이후에 재개합니다. 실행 중인 그룹 감시와 완료 결과 등록은 새 플러그인 실행 검증에서 분리합니다. [종료 증거 판정](../plans/backend/gpu-lease-design.md)을 따릅니다.

## Docker 실행과 복구

V57에서 파이프라인 및 단독 스테이지 실행 모드를 저장합니다. DockerAttemptDao는 MyBatisDockerAttemptDao와 mapper/stage/DockerAttempt.xml로 구현하며 appSqlSessionTemplate과 appTransactionManager를 사용합니다. 기본값은 NATIVE입니다. Docker는 로컬에 등록된 이미지로만 실행하며 CPU는 임대를 만들지 않습니다. GPU는 STARTING에서 컨테이너를 생성하고 ID와 RUNNING 커밋 후 시작합니다. 종료 요청은 [ADR-126](../decisions/ADR-126-running-termination.md)에 따라 처리합니다. 실행 종료와 컨테이너 정리는 독립적입니다. [Docker 실행 설계](../plans/backend/docker-plugin-runtime.md)를 참고합니다.
