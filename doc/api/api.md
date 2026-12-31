# API 계약

## 권한 검사 경계 변경 — 2026-11-09 확정

제한이 필요한 서비스 메서드에만 `@PreAuthorize`를 적용하며 모든 서비스에 강제하지 않습니다. 컨트롤러 퍼미션 체크는 완전히 제거하고 앞으로도 추가하지 않습니다. 서비스는 단일 계층으로 유지하며 여러 서비스 조합은 필요한 경우 업무별 상위 서비스에서 호출합니다. 서비스 Method Security 전환을 구현했으며 기존 관리 API의 필요 권한과 401·403·500 오류 계약은 유지합니다.

[ADR-026](../decisions/ADR-026-service-permission-boundary.md)에 따라 서비스 권한 검사를 구현했습니다. 이전 컨트롤러 권한 선언 의무·선언 누락 기본 거부·서비스 경계 보류 방침은 대체되었습니다. 비동기 인증 전달은 별도 보류 상태입니다.

상태: 초기 계약  
갱신일: 2026-11-08
기본 URL: `http://localhost:8080`

기존 메뉴·화면 API는 제거했습니다. [철거 안내](../archive/ui/api.md)를 참고하세요.

## 헬스체크

### `GET /api/health`

API 프로세스가 요청을 처리할 수 있는지 확인합니다.

성공 응답 `200 OK`:

```json
{ "status": "UP" }
```

이 엔드포인트는 인프라 및 외부 의존성의 상태까지 보장하지 않습니다.

## 개인 설정

두 API 모두 Bearer 인증이 필요합니다. 활성 계정을 확인할 수 없으면 401입니다. 대상은 인증된 본인으로 고정하며 역할이나 워크스페이스에 의존하지 않습니다.

- `GET /api/auth/preferences`는 200과 `{"theme":"DARK"}` 또는 `{"theme":"LIGHT"}`를 반환합니다. 저장된 값이 없으면 DARK입니다.
- `PUT /api/auth/preferences`는 같은 형식의 JSON을 받아 설정을 저장하고 본문 없이 204를 반환합니다. 필수 필드 `theme`이 없거나 DARK, LIGHT 외의 값이면 400입니다.

## 인증

`GET /api/auth/developer`는 활성 계정의 현재 `developer` 역할 여부를 `{"developer":true}` 또는 `{"developer":false}`로 반환합니다. Bearer 인증이 필요하며 유효한 활성 계정을 확인할 수 없으면 401입니다.

### `POST /api/auth/token`

아이디와 비밀번호를 검증하고 서명된 JWT access token을 발급합니다. 비밀번호는 서버에 저장된 BCrypt 해시와 비교합니다.

요청:

```json
{ "userId": "hong01", "password": "user-password" }
```

성공 응답 `200 OK`:

```json
{
  "accessToken": "<JWT>", "tokenType": "Bearer", "expiresIn": 900,
  "sessionId": "db78db79-bc25-4454-a94e-69115cc1957f", "refreshExpiresAt": 1797897600000,
  "userKey": "7c148350-7fe1-43b4-b78e-40ce34cbaf49",
  "userId": "hong01", "username": "홍길동"
}
```

존재하지 않거나 비활성화된 계정, 잘못된 비밀번호는 동일한 `401 Unauthorized` 응답을 반환합니다. 보호된 API에는 `Authorization: Bearer <JWT>` 헤더를 전달합니다. 액세스 토큰은 최대 15분 동안 유효합니다. 계정 생성·비밀번호 변경 API는 제공하지 않습니다.

userId는 필수·최대 100자의 로그인 아이디이며 실명 username으로 로그인하지 않습니다. username은 실명 미상일 때 null입니다. JWT sub와 서버 인증 주체는 userKey이며 로그인 아이디·실명을 내부 키로 다시 해석하지 않습니다. 기존 username 로그인 요청은 userId 누락으로 400이며 프런트·백엔드를 함께 전환합니다. [ADR-031](../decisions/ADR-031-user-identity-fields.md)을 따릅니다.

`local`과 `test` 프로파일은 각 YAML의 비운영 전용 JWT 서명 키를 사용합니다. `dev`와 `prod`는 외부 YAML의 `app.auth.jwt.secret`로 UTF-8 기준 32바이트 이상의 키를 주입해야 합니다. 테이블 정의는 [인증 테이블 정의서](../db-schema/tables/auth/auth-user.md)에 있습니다.

### 리프레시 토큰 갱신과 로그아웃

로그인과 갱신 성공 시 응답에 세션 UUID인 sessionId와 최초 로그인 7일 후의 고정 만료 시각 refreshExpiresAt(Unix 밀리초)을 반환합니다. 리프레시 토큰 원문은 refresh_<sessionId> 쿠키로만 전달합니다. 경로는 /api/auth이며 HttpOnly, SameSite=Strict, local 외 Secure를 사용합니다.

두 요청 모두 본문과 Bearer 없이 X-Session-Id 헤더에 sessionId를 담고 해당 쿠키를 전송합니다. 헤더 누락·형식 오류는 400입니다.

- POST /api/auth/refresh 성공 시 200과 로그인과 같은 응답을 반환하고 쿠키를 교체합니다. 기존 토큰 재사용·누락·만료·비활성 계정은 401입니다. expiresIn은 남은 세션 시간 이내로 제한됩니다.
- POST /api/auth/logout은 일치하는 세션을 삭제하고 쿠키를 만료시킨 뒤 204를 반환합니다. 기존 액세스 토큰은 자체 만료까지 유효합니다.

## API 접근 정책

- JWT 필터는 전달된 Bearer 토큰을 검증하며 공개 API에 잘못된 토큰을 보내도 401을 반환합니다. 로그인·헬스에는 인증이 필수는 아닙니다.
- 컨트롤러에는 권한 정책을 선언하거나 검사하지 않습니다. `@PublicApi`·`@RequirePermission`과 MVC 인가 인터셉터는 제거했습니다.
- 접근 제한이 필요한 서비스 메서드만 `@PreAuthorize`를 선언합니다. 기존 UI 관리 API는 [ADR-027](../decisions/ADR-027-remove-ui-module.md)에 따라 제거했으며 `/api/ui/**`는 더 이상 제공하지 않습니다. 로그인·인증과 서비스 권한 판정 기반은 유지합니다.
- 선언 없는 서비스는 일괄 거부하지 않습니다. 미등록 경로는 404 등 Spring MVC의 기본 HTTP 처리를 따르며 컨트롤러 선언 누락에 대한 별도 403 처리는 없습니다. 요청 본문 검증 등 HTTP 처리는 서비스 호출 전에 실행될 수 있습니다.
- 정상 CORS preflight는 기존 Spring CORS 처리에서 종료됩니다. HEAD 등 실제 서비스 실행 요청은 동일한 서비스 권한 검사를 거칩니다. 리소스 소유권·공유 범위는 해당 업무 규칙에서 별도로 검사합니다.
- 비동기 재디스패치 자체가 서비스 권한을 재검사하지는 않습니다. 비동기 작업 실행 주체 전달은 별도 미구현 과제입니다.
## 변경 원칙

데이터셋 생성의 현재 계약은 아래 절을 따릅니다.

- 새 API는 메서드, 경로, 요청/응답 예시, 오류 응답, 인증 요구 여부를 이 문서에 기록합니다.
- 호환성에 영향을 주는 변경은 버전 정책과 전환 계획을 먼저 설계합니다.
- 구현의 실제 계약이 문서와 다르면 둘 중 하나를 변경해 일치시킵니다.

## 데이터셋 생성

갱신일: 2026-11-11
상태: 구현됨

### POST /api/datasets

`Authorization: Bearer <JWT>`와 `dataset:item:create`가 필요합니다. 서비스 `@PreAuthorize`에 기능 권한과 `workspaceService.isMemberOfAll(workspaceIds)`를 AND로 명시합니다. 선택한 모든 공간이 ACTIVE이고 현재 사용자가 각 공간의 ACTIVE 멤버여야 합니다. OWNER·ADMIN 역할만으로 기능 권한을 대신하지 않습니다.

요청:

```json
{ "name": "도로 표지판 이미지", "description": "표지판 분류 학습용 이미지", "workspaceIds": ["00000000-0000-4000-8000-000000000001", "00000000-0000-4000-8000-000000000002"] }
```

name은 필수이며 공백만 있는 값을 허용하지 않고 공백 제거 전 최대 200자입니다. description은 선택이며 최대 2000자, 생략·null·빈 문자열·공백만 입력하면 null로 저장합니다. 두 값의 앞뒤 공백은 제거합니다. 이름 중복은 허용합니다.

workspaceIds는 하나 이상의 비어 있지 않은 공간 ID 배열이며 각 값은 최대 36자입니다. 중복은 제거합니다. 공간 하나라도 없거나 접근 불가하면 전체 요청을 403으로 거부하며 부분 저장하지 않습니다. 공간 없는 이전 클라이언트 요청은 400입니다. 선택 공간마다 다른 ID의 독립 데이터셋을 하나씩 만들고 한 app 트랜잭션으로 저장합니다. 같은 이름·설명으로 시작하지만 이후 변경은 공간별로 독립적입니다.

성공 응답: 201 Created, 생성된 데이터셋 배열. 중복 제거한 요청 공간 순서입니다.

배열 항목 예시:

```json
{
  "datasetId": "16ad971f-74a4-47ba-b451-2dd611e60220",
  "name": "도로 표지판 이미지",
  "description": "표지판 분류 학습용 이미지",
  "createdAt": "2026-11-10T12:00:00.123456Z",
  "updatedAt": "2026-11-10T12:00:00.123456Z",
  "createdBy": "7c148350-7fe1-43b4-b78e-40ce34cbaf49",
  "updatedBy": "7c148350-7fe1-43b4-b78e-40ce34cbaf49",
  "workspaceId": "00000000-0000-4000-8000-000000000001"
}
```

ID·생성일시·수정일시·작업자는 서버가 생성하며 요청에 같은 이름의 필드를 보내도 사용하지 않습니다. 생성일시에는 날짜·시간이 함께 포함됩니다. DB에는 마이크로초 정밀도의 시간대 포함 타임스탬프, 응답에는 ISO 8601 문자열을 사용합니다. 생성 시 두 일시와 두 작업자가 각각 같습니다. Location 헤더나 상세 URL을 생성 응답에 반환하지 않습니다.

위 객체는 응답 배열의 첫 항목 예시입니다. 위 요청은 해당 객체와 두 번째 공간의 별도 datasetId·workspaceId 객체를 담은 배열을 반환합니다. createdBy와 updatedBy는 인증된 사용자의 내부 userKey입니다. userId와 username은 기록하지 않으며 로그인 아이디·실명 변경에도 이 값은 유지됩니다.

| 오류 | 조건 |
|---|---|
| 400 | 누락·공백 이름, 길이 초과, 빈·누락·잘못된 workspaceIds, 잘못된 JSON·요청 본문 |
| 401 | 인증 없음·토큰 오류·만료, 계정 없음·비활성 |
| 403 | 생성 기능 권한 없음 또는 선택 공간 중 하나 이상에 활성 멤버십 없음 |
| 500 | DB 저장 등 서버 오류 |

요청 본문 검증은 서비스 인증 판정보다 먼저 실행될 수 있습니다. 클라이언트는 서버 오류 본문을 직접 표시하지 않고 상태에 따라 안내합니다. 생성 요청의 자동 재시도는 하지 않습니다. 수정 API는 아직 제공하지 않습니다. 저장 구조는 [dataset 테이블](../db-schema/tables/dataset/dataset.md), 현재 결정은 [ADR-034](../decisions/ADR-034-independent-dataset-creation.md)를 참고합니다.

## 데이터셋 삭제

### DELETE /api/datasets/{datasetId}

요청 본문 없이 활성 계정 JWT와 `dataset:item:delete` 권한으로 호출합니다. 서버가 대상 데이터셋의 실제 workspace_id를 확인하므로 사용자 키·소유자·공간 ID를 요청에서 받아 신뢰하지 않습니다.

아래 조건을 모두 충족해야 합니다.

- 공간이 ACTIVE이며 현재 사용자가 그 공간의 ACTIVE 멤버.
- 해당 공간의 OWNER 또는 ADMIN이거나, dataset.created_by가 현재 사용자의 내부 user_key와 일치.
- 공통 `dataset:item:delete` 기능 권한 보유. 운영자도 생략 불가.

성공은 `204 No Content`이며 dataset DB 행을 물리 삭제합니다. 독립 생성된 다른 공간의 데이터셋은 유지합니다. 목록 선택 삭제 UI는 이 API를 항목별 호출하고 부분 실패를 안내합니다. 이미지 업로드 도입 이후 dataset_image 메타데이터는 FK CASCADE로 함께 삭제합니다. 실제 이미지 파일 삭제·배치는 아직 없습니다.

| 응답 | 조건 |
|---|---|
| 204 | 허용된 대상 1건 삭제, 응답 본문 없음 |
| 401 | 인증 없음·토큰 오류·만료·계정 없음·비활성 |
| 403 | 기능 권한 없음, 비멤버·비활성 공간/멤버십, 일반 사용자의 다른 생성자 데이터, 미귀속 또는 없는 대상, 조건 변경 후 삭제 0건 |
| 409 | 확정 데이터셋 버전이 존재하여 삭제 금지 |
| 500 | DB 등 서버 오류 |

서비스 `@PreAuthorize`에 기능 권한과 `datasetService.canDelete(datasetId)`를 AND로 선언합니다. 실제 DELETE에도 동일한 공간·멤버·운영자/생성자 조건을 적용하며 실패를 성공으로 처리하지 않습니다. 삭제 API의 자동 재시도는 하지 않습니다. 반복 삭제는 대상이 없어 403이며 204로 간주하지 않습니다. [ADR-035](../decisions/ADR-035-dataset-deletion-authorization.md)를 따릅니다.

## 데이터셋 목록

### GET /api/datasets

활성 계정 JWT와 `dataset:item:read` 권한이 필요합니다. 사용자 키·워크스페이스 선택 쿼리 없이 서버 인증 컨텍스트의 내부 user_key로 조회합니다. ACTIVE 멤버인 ACTIVE 공간에 속한 데이터셋만 반환합니다. 생성자는 조회 범위에 영향을 주지 않습니다. 공간별 독립 데이터셋은 각각 한 행이며 귀속 workspaceId·workspaceName을 반환합니다.

200 응답은 아래 항목들의 배열이며 빈 결과는 `[]`입니다. 최신 createdAt 역순, 동률 datasetId 오름차순입니다. 검색·페이지·필터는 현재 제공하지 않습니다.

```json
[{
  "datasetId": "16ad971f-74a4-47ba-b451-2dd611e60220",
  "name": "도로 표지판 이미지",
  "description": null,
  "createdAt": "2026-11-11T12:00:00.123456Z",
  "updatedAt": "2026-11-11T12:00:00.123456Z",
  "workspaceId": "00000000-0000-4000-8000-000000000001",
  "workspaceName": "공통 워크스페이스",
  "creatorUserId": "hong01",
  "creatorUsername": "홍길동",
  "imageCount": 12,
  "fileCount": 5
}]
```

미귀속 데이터·승인 대기·탈퇴·제거·비활성 공간은 제외합니다. 인증 오류는 401, 조회 기능 권한 없음은 403, 조회 장애는 500입니다. 멤버십은 요청 시 DB에서 확인하며 JWT에 고정하지 않습니다.

생성자 정보는 dataset.created_by 내부 키를 auth_user.user_key에 LEFT JOIN하여 현재 user_id·username을 반환합니다. 생성 당시 이름의 스냅샷이 아닙니다. creatorUserId는 로그인 ID, creatorUsername은 실명입니다. 실명 미등록이면 creatorUsername이 null이며 계정이 없으면 두 값 모두 null입니다. 생성자 계정이 없어도 데이터셋은 조회 결과에 남습니다. 그리드는 null을 `-`로 표시합니다.

2026-11-13: imageCount는 해당 dataset_id에서 is_deleted=false인 dataset_image 메타데이터 행 수이며 없으면 0입니다. 교체된 이전 버전과 썸네일 파일은 별도로 세지 않으며 썸네일 미생성 과거 활성 이미지도 포함합니다. 실제 디스크를 스캔하지 않습니다. 목록 조회 SQL 안에서 집계하므로 데이터셋마다 별도 HTTP·DAO 요청을 추가하지 않습니다. 목록 표는 워크스페이스 다음에 「이미지 개수」를 표시합니다.

fileCount는 같은 dataset_id의 dataset_file 중 is_deleted=false인 현재 활성 행 수이며 없으면 0입니다. 삭제·교체된 이전 버전과 이력은 제외합니다. 데이터 파일 탭에 등록한 이미지는 fileCount에만 포함됩니다. 목록 SQL에서 이미지 개수와 독립적으로 집계하여 두 하위 테이블을 함께 JOIN할 때 생기는 중복 집계를 피합니다. 기존 dataset:item:read 및 활성 공간 멤버십 범위를 유지하며 개수 조회에 별도 파일 권한·HTTP 요청은 추가하지 않습니다. 목록은 이미지 개수 다음에 「데이터 파일 개수」를 표시합니다.

## 데이터셋 상세

### GET /api/datasets/{datasetId}

2026-11-12 구현. 활성 계정 JWT와 `dataset:item:read` 권한이 필요합니다. 서비스에서 기능 권한을 검사하고 조회 SQL에서 대상의 실제 workspace_id와 인증 컨텍스트의 user_key로 ACTIVE 공간의 ACTIVE 멤버인지 확인합니다. 생성자·관리자도 멤버 조건을 생략하지 않습니다. 클라이언트가 보낸 사용자·공간 정보는 접근 판정에 사용하지 않습니다.

성공은 `200 OK`이며 위 목록 항목과 동일한 11개 필드(imageCount·fileCount 포함)의 단일 객체를 반환합니다. 이미지 목록은 포함하지 않습니다. 인증 없음·오류·만료·비활성 계정은 401, 기능 권한 없음·비멤버·비활성 공간·미귀속·존재하지 않는 대상은 모두 403입니다. 조회 장애는 500입니다. 대상 존재 여부를 별도로 공개하지 않습니다.

프런트는 목록의 이름 버튼에 포인터를 표시하고 클릭할 때 이 API로 새로 조회하여 상세 모달을 엽니다. 로딩·오류·수동 재시도를 제공하고 닫기 또는 Escape로 닫습니다. 닫을 때 진행 중 조회를 취소합니다.

## 데이터셋 이미지 업로드

### 이미지 기능 권한

2026-11-13 [ADR-040](../decisions/ADR-040-image-permissions.md)에 따라 데이터셋 기능 권한과 독립적으로 관리합니다.

| 기능 | 기능 권한 | 대상 조건 |
|---|---|---|
| 관리 대상 목록·이미지 목록·원본·썸네일 | dataset:image:read | 활성 공간의 ACTIVE 멤버 |
| 일반 신규 업로드 | dataset:image:upload | 활성 멤버이며 공간 OWNER·ADMIN 또는 데이터셋 생성자 |
| 수정 업로드 | dataset:image:update | 위와 동일. 이름 미일치로 신규 등록 시 upload도 필요 |
| 개별 이미지 삭제 | dataset:image:delete | 활성 멤버이며 공간 OWNER·ADMIN 또는 데이터셋 생성자 |

운영자도 기능 권한을 가져야 합니다. 이미지 조회에서 dataset:item:read를 요구하거나 dataset 상세 서비스를 호출하지 않습니다. 데이터셋 삭제에 따른 하위 이미지 처리는 dataset:item:delete로 승인된 작업이며 이미지 delete를 추가 요구하지 않습니다.

### GET /api/datasets/image-targets

이미지 관리의 데이터셋 선택 목록입니다. 활성 계정 JWT와 dataset:image:read로 현재 가입한 활성 공간의 데이터셋을 조회합니다. `200 [{"datasetId":"...","name":"...","workspaceId":"...","workspaceName":"..."}]`, 최신 생성순·동률 ID 오름차순이며 없으면 `[]`입니다. 데이터셋 설명·생성자·이미지 개수는 이 응답에 포함하지 않습니다. 인증 오류 401, 이미지 읽기 권한 없음 403, 조회 장애 500입니다. 일반 데이터셋 목록 GET /api/datasets의 dataset:item:read 계약은 그대로입니다.

### POST /api/datasets/{datasetId}/images

선택 쿼리 `replaceExisting`는 Boolean, 기본 false입니다. true는 서버의 활성 원본 경로를 기준으로 등록 또는 교체합니다. 위 쓰기 대상 조건과 경로가 존재할 때 dataset:image:update 권한이 필요합니다. 동일 데이터셋·원본명의 활성 이미지가 있으면 이전 행을 삭제 표시하고 새 imageId로 교체하여 versionCount를 +1 합니다. 이전 원본·썸네일과 DB 행은 지우지 않습니다. 없으면 dataset:image:upload 권한을 검사하여 새 파일·버전 1로 등록합니다. 성공은 양쪽 모두 201입니다. 기존 false의 중복 409 동작은 유지됩니다. 수정 모드는 반복 요청 시 버전이 추가되므로 자동 재시도하지 않습니다. [버전·이력 결정](../decisions/ADR-039-image-version-history.md)을 따릅니다.

`multipart/form-data`의 `file` 필드로 이미지 한 개를 보냅니다. 일반 모드는 dataset:image:upload, 수정 모드는 dataset:image:update를 서비스 @PreAuthorize에 명시하며 이미지 대상 판정을 AND로 검사합니다. 활성 공간·ACTIVE 멤버십과 공간 OWNER·ADMIN 또는 dataset.created_by 일치 조건을 적용하고 실제 이미지 INSERT·삭제 표시 SQL에서도 범위를 확인합니다. 데이터셋 읽기·수정·삭제 기능 권한을 재사용하지 않습니다.

선택 텍스트 필드 description은 파일별 설명이며 최대 2,000자입니다. 생략·빈 값·공백만 있는 값은 NULL로 저장하고 그 외 값은 원문을 보존합니다. 수정 업로드도 새 버전에 입력 설명을 저장하며 비워 두면 새 버전의 설명은 NULL입니다. 이전 버전의 설명은 보존됩니다. 길이 초과는 400이며 해당 업로드를 저장하지 않습니다.

이미지는 로컬 파일, 원본명·저장 상대 경로 등 메타데이터는 DB에 저장합니다. 기본 파일당 제한은 10MB이며 YAML에서 변경할 수 있습니다. 실제 콘텐츠를 판독한 PNG·JPEG·GIF·BMP와 첫 이미지 4천만 화소 이하를 허용합니다. 클라이언트 MIME·확장자는 검증 근거가 아닙니다. 클라이언트 경로를 제외한 원본 파일명은 공백을 임의로 제거하지 않고 최대 255자로 보존합니다. 새로 업로드하거나 교체한 원본은 기본 설정에서 저장 루트 기준 `{dataset_id}/images/{image_id}.{확장자}`에, 썸네일은 같은 폴더의 `{image_id}-thumbnail.png`에 저장합니다. `image_id`는 서버가 발급한 UUID이며, 기존 이미지와 썸네일은 DB에 기록된 경로에서 조회합니다.

같은 데이터셋의 원본명이 같으면 409이며 대소문자는 구분합니다. 다른 데이터셋에는 동일 이름을 허용합니다. DB UNIQUE도 적용하므로 동시에 전송해도 중복 저장되지 않습니다. 각 요청은 독립 트랜잭션입니다. 2026-11-13 사용자 후속 요청으로 이미지 관리의 업로드 모달을 구현했으며 여러 파일을 단건 순차 전송해 파일별 결과를 표시합니다.

성공은 201 Created입니다.

```json
{
  "imageId": "f037b045-1051-43cc-92cc-974047965854",
  "datasetId": "16ad971f-74a4-47ba-b451-2dd611e60220",
  "originalFilename": "도로표지판.png",
  "description": "교차로 진입 방향의 표지판",
  "mediaType": "image/png",
  "sizeBytes": 51200,
  "createdAt": "2026-11-12T12:00:00.123456Z",
  "firstRegisteredAt": "2026-11-12T12:00:00.123456Z",
  "createdBy": "7c148350-7fe1-43b4-b78e-40ce34cbaf49",
  "updatedAt": "2026-11-12T12:00:00.123456Z",
  "updatedBy": "7c148350-7fe1-43b4-b78e-40ce34cbaf49",
  "versionCount": 1,
  "creatorUserId": "hong01",
  "creatorUsername": "홍길동",
  "updaterUserId": "hong01",
  "updaterUsername": "홍길동",
  "thumbnailUrl": "/api/datasets/16ad971f-74a4-47ba-b451-2dd611e60220/images/f037b045-1051-43cc-92cc-974047965854/thumbnail"
}
```

| 응답 | 조건 |
|---|---|
| 201 | 원본·썸네일·DB·이력 등록 성공 |
| 400 | 비어 있거나 과도한 파일명, 빈 파일, 유효하지 않은 이미지·형식·화소 또는 서비스 크기 제한 위반 |
| 401 | 미인증·토큰 오류·계정 없음·비활성 |
| 403 | 업로드 기능 권한 없음, 운영자/생성자 조건·활성 공간·멤버십 불충족, 없는 대상 |
| 409 | 같은 데이터셋에 동일 원본 파일명 존재. 안내 문구: “이미 존재하는 이미지입니다.” |
| 413 | HTTP multipart 파일/요청 크기 제한 초과 |
| 500 | 파일 저장·DB 장애 |

업로드 시 원본과 별도 PNG 썸네일을 함께 저장합니다. 긴 변 기본 256px, 비율 유지, 작은 이미지 확대 없음이며 GIF는 첫 프레임을 사용합니다. 파일·DB·이력 저장 실패 시 삭제 표시·새 버전·이력을 롤백하고 이번에 작성한 두 파일만 정리합니다. 기존 파일은 보존합니다. 정리 실패·프로세스 중단의 한계는 [저장 운영](../operations/deployment.md)에 기록합니다. 실제 파일 경로는 응답에 노출하지 않습니다. 자동 재시도는 없으며 응답을 받지 못하면 아래 목록으로 확인합니다.

### GET /api/datasets/{datasetId}/images

응답의 firstRegisteredAt은 previous_image_id 연결을 따라 찾은 같은 이미지 계열의 버전 1 created_at입니다. 첫 등록 시 createdAt과 같고 교체 후에도 유지됩니다. createdAt은 현재 버전 자체의 등록일시이며 목록에서 「현재 버전 등록일시」로 표시합니다. 파일명이 같더라도 삭제 후 새로 등록한 별도 계열이나 다른 데이터셋의 시각을 섞지 않습니다. 보존된 이전 버전 행에서 조회 시 계산하므로 신규 저장 컬럼·이관은 없습니다. 기존 연결이 손상되어 버전 1을 찾지 못하면 null이며 화면은 `-`로 표시합니다.

활성 계정 JWT와 dataset:image:read 및 대상 데이터셋의 활성 공간·ACTIVE 멤버십이 필요합니다. 데이터셋 상세 서비스의 dataset:item:read 검사를 경유하지 않습니다. 200은 위 메타데이터 객체의 배열이며 삭제 표시 버전을 제외하고 createdAt DESC·imageId ASC입니다. 없으면 `[]`, 인증 오류는 401, 기능 권한 또는 공간 접근 불가는 403, 장애는 500입니다. 일반 활성 멤버도 이미지 읽기 권한이 있으면 조회할 수 있습니다. 기존 썸네일 미생성 이미지의 thumbnailUrl은 null입니다. 등록자·수정자 ID/이름은 각 감사 user_key로 LEFT JOIN한 현재 로그인 ID·실명이며 미등록·삭제 계정은 null입니다. createdBy·updatedBy는 내부 키입니다. 새 버전 행의 생성 감사 정보는 해당 버전 업로더이며 최초 업로더는 보존된 이전 버전·이력에서 추적합니다.

### GET /api/datasets/{datasetId}/images/{imageId}/thumbnail

위 목록과 동일한 JWT·읽기 권한·데이터셋 접근 범위를 검사합니다. 성공은 `200 image/png`, `Cache-Control: no-store`이며 PNG 바이트를 반환합니다. URL만으로 공개 접근할 수 없으며 클라이언트는 Authorization Bearer 헤더를 포함해 요청해야 합니다. 인증 오류 401, 데이터셋 접근 불가 403, 접근 가능한 데이터셋 안의 이미지 없음·삭제 표시 버전·다른 데이터셋 이미지·썸네일 미생성·파일 없음 404, 파일 읽기 장애 500입니다.

### GET /api/datasets/{datasetId}/images/{imageId}/content

현재 활성 버전의 원본 바이트를 반환합니다. JWT·dataset:image:read·대상 공간 접근 범위는 썸네일과 동일하며 이전 삭제 표시 버전은 조회할 수 없습니다. 성공은 200, 검증된 원본 mediaType(PNG·JPEG·GIF·BMP)의 Content-Type과 `Cache-Control: no-store`입니다. 인증 오류 401, 기능 권한 또는 공간 접근 불가 403, 이미지 없음·다른 데이터셋 이미지·삭제 표시·파일 없음 404, 파일 읽기 장애 500입니다. 저장 경로·공개 URL을 제공하지 않습니다. 프런트는 인증된 응답을 object URL로 표시하고 상세 모달 종료 시 해제합니다.

생성·교체·이미지 삭제·데이터셋 삭제 이력은 같은 app 트랜잭션에서 dataset_image_history에 저장합니다. 데이터셋 삭제 시 현재 이미지 DELETE 스냅샷을 남긴 뒤 기존 FK CASCADE로 버전 행을 제거하며 이력·실제 파일은 유지합니다. 이력 조회 API는 아직 제공하지 않습니다.

### DELETE /api/datasets/{datasetId}/images/{imageId}

현재 활성 이미지 한 개를 삭제 표시합니다. 활성 계정 JWT와 dataset:image:delete, 대상 데이터셋의 활성 공간·ACTIVE 멤버십 및 공간 OWNER·ADMIN 또는 데이터셋 생성자 조건이 필요합니다. 서비스 @PreAuthorize에 기능 권한과 canDelete를 AND로 선언하며 실제 변경 SQL도 같은 대상 조건을 검사합니다. 이미지 read·upload·update나 데이터셋 기능 권한을 대신 사용하지 않습니다.

성공은 204 No Content입니다. DB 행·원본·썸네일은 보존하고 is_deleted=true 및 수정 시각·작업자만 변경합니다. 생성 감사 값과 버전 번호는 유지하며 같은 트랜잭션에 DELETE 이력을 저장합니다. 목록·개수·원본/썸네일 조회에서 제외됩니다. 삭제 후 같은 이름의 신규 업로드는 새 ID·버전 1입니다.

| 응답 | 조건 |
|---|---|
| 204 | 삭제 표시·이력 저장 성공 |
| 401 | 미인증·토큰 오류·계정 없음/비활성 |
| 403 | delete 권한 또는 대상 조건 불충족, 없는 데이터셋 |
| 404 | 접근 가능한 데이터셋 안의 이미지 없음·다른 데이터셋 이미지·이미 삭제되거나 교체된 ID |
| 500 | DB·이력 저장 장애. 트랜잭션 롤백 |

현재 imageId만 처리하므로 오래된 목록의 삭제 요청이 같은 원본명의 새 버전을 삭제하지 않습니다. 프런트 선택 삭제는 확인 후 단건 순차 호출하고 성공 행만 제거하며 실패 행·선택·사유를 보존합니다. 항목별 독립 트랜잭션이며 자동 재시도하지 않습니다. 통신 단절은 결과를 확정할 수 없어 목록 새로고침을 안내합니다. [ADR-041](../decisions/ADR-041-image-logical-deletion.md)을 따릅니다.

### PATCH /api/datasets/{datasetId}/images/descriptions

선택한 이미지 설명들을 하나의 트랜잭션으로 저장합니다. 활성 계정 JWT와 dataset:image:update, 대상 데이터셋의 활성 공간·ACTIVE 멤버십·공간 OWNER/ADMIN 또는 데이터셋 생성자 조건이 필요합니다. 서비스 @PreAuthorize와 실제 수정 SQL에서 범위를 확인합니다.

```json
{"items":[{"imageId":"f037b045-1051-43cc-92cc-974047965854","description":"변경한 설명"},{"imageId":"79eced1a-2aca-4ac3-8ab5-71b89276598d","description":null}]}
```

items는 필수·1건 이상이며 중복 imageId는 400입니다. imageId는 필수·최대 36자, description은 최대 2,000자입니다. null·생략·빈 값·공백만 있는 설명은 삭제를 뜻합니다. 현재 활성 이미지 ID만 처리하므로 삭제·교체된 행이나 다른 데이터셋 이미지가 있으면 404로 전체 롤백합니다. 성공 200은 요청 순서대로 저장한 이미지 메타데이터 배열이며 description·수정자 표시·updatedAt을 포함합니다.

변경 시 설명과 수정 감사 값만 갱신하고 같은 트랜잭션에 UPDATE 이력을 추가합니다. 버전 번호·생성 감사 값·원본·썸네일은 유지합니다. 401은 인증 오류, 403은 기능 권한/대상 조건 미충족, 400은 입력 오류, 404는 대상 이미지 없음, 500은 DB·이력 저장 장애입니다. 하나라도 실패하면 전부 롤백하며 부분 성공 응답은 없습니다. 통신 단절은 결과가 불명확하므로 자동 재시도하지 않습니다.

프런트는 선택된 실제 변경 행만 전송합니다. 저장 확인창에는 미선택된 변경 행 수와 성공 후 편집 내용 초기화만 안내합니다. 성공 시 미선택 편집은 원본으로 초기화하고 실패 시 편집·선택을 유지합니다. 선택된 변경 행이 0이면 확인 후 프런트 편집만 초기화하며 빈 PATCH를 보내지 않습니다. [ADR-042](../decisions/ADR-042-image-descriptions.md)를 따릅니다.

## 가입 워크스페이스 목록

### GET /api/workspaces

활성 계정 JWT가 필요하며 별도 기능 권한은 요구하지 않습니다. 현재 사용자가 ACTIVE 멤버인 ACTIVE 공간의 `[{"workspaceId":"...","name":"..."}]`를 이름·ID 오름차순으로 반환합니다. 없으면 `[]`입니다. 생성 화면에서 선택할 공간을 제공하며 전체 공간 탐색·관리 API가 아닙니다. 미인증·비활성 계정은 401, 조회 장애는 500입니다.

## 데이터 파일 API — 2026-11-13

현재 데이터셋 관리 화면은 이미지 파일과 데이터 파일 탭을 제공합니다. 이미지 API는 유지하며 데이터 파일은 다음의 독립 계약을 사용합니다.

| 메서드·경로 | 기능 | 기능 권한 |
|---|---|---|
| GET /api/datasets/file-targets | 접근 가능한 데이터셋·워크스페이스 선택 목록 | dataset:file:read |
| GET /api/datasets/{datasetId}/files | 활성 파일 목록 | dataset:file:read |
| POST /api/datasets/{datasetId}/files | multipart 단건 등록 | dataset:file:upload |
| POST /api/datasets/{datasetId}/files?replaceExisting=true | 활성 원본 경로에 따라 신규 등록 또는 교체 | 신규 dataset:file:upload, 교체 dataset:file:update |
| PATCH /api/datasets/{datasetId}/files/descriptions | 설명 일괄 저장 | dataset:file:update |
| DELETE /api/datasets/{datasetId}/files/{fileId} | 삭제 표시, 성공 204 | dataset:file:delete |
| GET /api/datasets/{datasetId}/files/{fileId}/content | 원본 다운로드 | dataset:file:read |

모든 요청은 인증이 필요합니다(미인증 401). 조회는 활성 공간의 활성 멤버, 쓰기는 추가로 공간 OWNER/ADMIN 또는 데이터셋 생성자여야 합니다. 이미지·데이터셋 권한으로 대신 허용하지 않습니다. replaceExisting=true 요청의 권한은 서버가 확인한 활성 원본 경로의 존재 여부에 따라 결정합니다. 대상 조건·권한 불충족은 403, 접근 가능한 데이터셋에서 파일 부재·삭제·다른 데이터셋 파일은 404입니다.

POST는 file과 선택 description(최대 2,000자)을 받습니다. 정상 201이며 replaceExisting=false(기본값)에서 동일 데이터셋의 활성 원본명 중복은 409입니다. 다른 데이터셋의 같은 이름은 허용합니다. 원본명은 단일 파일명 또는 선택 폴더부터의 상대 경로로, 전체 1~1,024자·요소별 최대 255자이며 빈 파일·파일별 제한 초과·잘못된 설명은 400입니다. 서버 multipart 한도 초과는 파일별 서비스 검증 전에 거부될 수 있습니다. ADR-044에 따라 이미지도 허용하며 확장자·파일 시그니처로 유형을 판별하거나 거부하지 않습니다. 모든 파일을 원본 바이너리로 보관하고 썸네일은 생성·관리하지 않습니다. 이미지 탭과 데이터 파일 탭의 원본명 중복 검사는 서로 독립적입니다.

목록·등록 응답은 fileId, datasetId, originalFilename, description, mediaType, sizeBytes, createdAt, updatedAt, createdBy, updatedBy, versionCount, firstRegisteredAt, creatorUserId, creatorUsername, updaterUserId, updaterUsername입니다. 데이터 파일은 파싱하지 않는 원본 바이너리이며 mediaType은 application/octet-stream입니다. 콘텐츠는 이 형식과 UTF-8 원본명 Content-Disposition: attachment, Cache-Control: no-store로 반환합니다. 썸네일·인라인 미리보기는 제공하지 않습니다.

설명 PATCH 요청은 {"items":[{"fileId":"UUID","description":"설명 또는 null"}]}이며 변경된 파일 배열을 반환합니다. 빈 설명은 NULL, 선택 행 전체를 단일 트랜잭션으로 저장하며 하나라도 실패하면 이력까지 롤백합니다. 설명 변경은 버전을 올리지 않습니다.

수정 업로드는 기존 행에 삭제 표시하고 새 fileId·버전+1·previousFileId를 생성하며 새 설명은 업로드 입력을 사용합니다. 이전 파일과 이력은 보존합니다. 일반 삭제도 파일을 지우지 않으며 현재 목록·다운로드에서 제외합니다. 최초 등록 시각은 이전 버전 연결에서 계산합니다. 별도 이력 조회 API는 아직 없습니다. 데이터셋 삭제는 기존 dataset:item:delete 조건으로 하위 파일 DELETE 이력을 남기고 메타데이터를 FK CASCADE로 제거하되 물리 파일·이력은 보존합니다.

## 이미지·데이터 파일 폴더 업로드 — 2026-11-13

두 POST 업로드 API에 선택 multipart 필드 relativePath를 추가했습니다. 예: file=sample.png, relativePath=선택폴더/하위/sample.png. 응답·목록 originalFilename과 이력에 이 경로를 보존합니다. 일반·수정 업로드 모두 동일합니다. relativePath 생략 시 기존처럼 multipart 파일명에서 마지막 파일명만 저장합니다.

서버는 구분자를 /로 통일하며 전체 1,024자·각 요소 255자 제한, 빈 요소·절대 경로·드라이브 표기·. 또는 ..·제어 문자 금지를 적용합니다. 잘못된 경로는 400입니다. 동일 데이터셋·동일 유형 내 전체 경로를 기준으로 중복 409와 교체를 판정합니다. 선택폴더/a/image.png와 선택폴더/b/image.png는 별개입니다. 폴더 업로드는 기존 단건 API 순차 호출이며 파일별 성공·실패가 독립적입니다. 빈 폴더는 등록하지 않습니다.

개별 데이터 파일의 Content-Disposition 다운로드명은 전체 경로의 마지막 파일명입니다. 새로 업로드하거나 교체한 데이터 파일은 기본 설정에서 저장 루트 기준 `{dataset_id}/files/{file_id}{확장자}`에 저장합니다. `file_id`는 서버가 발급한 UUID이며, 확장자는 원본 경로의 마지막 파일명에서 점을 포함해 추출합니다. 확장자가 없으면 UUID만 사용합니다. 기존 데이터 파일은 DB에 기록된 경로에서 조회합니다. 권한·형식별 썸네일 정책은 유지합니다. [ADR-046](../decisions/ADR-046-folder-upload-original-paths.md)을 따릅니다.

## 아티팩트와 파일

아티팩트 생명주기는 같은 프로세스의 내부 서비스에서 관리합니다. 이전 REST 경로는 [이력](../archive/artifact-rest-api/README.md)에 보관합니다.

## 데이터셋 전체 목록 버전 — 2026-11-23

모든 요청은 활성 계정 JWT와 ACTIVE 공간의 ACTIVE 멤버십이 필요합니다. 새 권한은 dataset:version:read와 dataset:version:create이며 기존 이미지·파일 권한만으로 버전 전체를 읽거나 생성할 수 없습니다. 버전 read는 해당 공간의 스냅샷 이미지·데이터 파일 메타데이터와 원본 다운로드를 함께 허용하므로 역할 부여 시 범위를 고려합니다. 관리자는 권한 검사를 우회하지 않습니다.

| 메서드·경로 | 권한·조건 | 결과 |
|---|---|---|
| GET /api/datasets/version-targets | dataset:version:read | 가입한 활성 공간의 데이터셋 선택 목록, 200 |
| POST /api/datasets/{datasetId}/versions | dataset:version:create + 기존 데이터셋 관리 범위 | 스냅샷 생성, 201 |
| GET /api/datasets/{datasetId}/versions | dataset:version:read | 최신 버전 번호순 배열, 200 |
| GET /api/datasets/{datasetId}/versions/{versionId} | dataset:version:read | 고정 버전 메타데이터, 200 |
| GET /api/datasets/{datasetId}/versions/{versionId}/entries | dataset:version:read | 이미지·데이터 파일 전체 구성 배열, 200 |
| GET /api/datasets/{datasetId}/versions/{versionId}/images/{imageId}/content | dataset:version:read | 당시 이미지 원본 바이트 |
| GET /api/datasets/{datasetId}/versions/{versionId}/images/{imageId}/thumbnail | dataset:version:read | 해당 버전 이미지의 PNG 썸네일. 구성에 없거나 썸네일이 없으면 404 |
| GET /api/datasets/{datasetId}/versions/{versionId}/files/{fileId}/content | dataset:version:read | 당시 데이터 파일 원본 바이트 |

관리 범위는 해당 공간의 OWNER·ADMIN 또는 데이터셋 생성자입니다. 일반 활성 멤버는 read로 조회할 수 있지만 create 권한만 추가받았다고 다른 생성자의 데이터셋을 버전으로 만들 수는 없습니다. 버전 선택 목록은 dataset:item:read나 이미지·파일 read 없이도 version:read로 조회합니다.

생성 요청은 JSON {"changeNote":"학습 입력 고정"} 또는 {}입니다. 설명은 선택·최대 2000자이며 공백만 있으면 null입니다. 클라이언트가 버전 ID·번호·파일 목록·작업자를 보내도 사용하지 않습니다. 서버가 UUID·번호를 발급하고 잠근 시점의 활성 파일 전체를 캡처합니다. 빈 데이터셋도 허용합니다.

버전 응답 필드: versionId, datasetId, versionNumber, name, description, changeNote, imageCount, fileCount, createdAt, updatedAt, createdBy, updatedBy, creatorUserId, creatorUsername. name·description은 당시 값, 시각은 ISO 8601, 작업자는 내부 user_key입니다. 표시용 creatorUserId·creatorUsername은 현재 계정에서 LEFT JOIN하므로 계정 변경·부재 시 값이 달라지거나 null일 수 있습니다.

구성 응답 필드: kind(images/files), entryId, originalFilename, description, mediaType, sizeBytes, versionCount, sourceCreatedAt, sourceCreatedBy. 형식·크기·이름·설명·개별 버전 정보는 스냅샷 값입니다. kind·원본명·ID 순으로 반환합니다. 검색·페이지·버전 비교는 제공하지 않습니다.

다운로드는 현재 파일 API를 경유하지 않고 해당 버전의 구성 연결로 읽습니다. 교체되거나 현재 목록에서 논리 삭제된 파일도 읽을 수 있지만 다른 버전의 파일 ID를 섞으면 404입니다. 저장 경로를 노출하지 않고 attachment·no-store·application/octet-stream으로 스트리밍합니다.

| 오류 | 조건 |
|---|---|
| 400 | 변경 설명 2000자 초과 등 잘못된 요청 |
| 401 | 인증 없음·만료·비활성 계정 |
| 403 | 권한 없음·비멤버·비활성 공간·조회 불가 데이터셋·생성 관리 범위 밖 |
| 404 | 접근 가능한 데이터셋에 해당 버전 없음·버전에 없는 파일·실파일 없음 |
| 409 | 기존 DELETE /api/datasets/{id}에서 확정 버전 존재 시 삭제 차단 |
| 5xx | DB·스토리지 등 서버 장애 |

영구 버전의 내용은 고정됩니다. `DELETE /api/datasets/{datasetId}/versions/{versionId}`는 영구 버전에 삭제 표시를 적용합니다. `DELETE /api/datasets/{datasetId}/versions/drafts/{draftId}`는 해당 편집본을 삭제합니다. 두 요청 모두 `dataset:item:delete`와 데이터셋 관리 조건이 필요하며, 성공은 204, 접근 가능한 데이터셋에 대상이 없거나 이미 삭제되었으면 404입니다.

영구 버전 삭제 후 목록·상세·다운로드에서 제외됩니다. 기존 편집본의 구성과 기준 버전 번호(`baseVersionNumber`)는 유지되며 영구 버전으로 확정할 수 있습니다. 원본 바이트와 버전 구성은 보존합니다. 버전 행이 있는 데이터셋의 삭제 보호는 유지합니다. [ADR-056](../decisions/ADR-056-dataset-version-deletion.md)

버전 생성은 자동 재시도하지 않습니다. 통신 장애·새로고침 중단으로 결과를 확인하지 못한 경우 목록을 먼저 조회합니다. 별도 멱등 요청 키는 도입하지 않았으므로 사용자가 다시 생성하면 새 번호의 독립 버전이 생길 수 있습니다.

## 영구 버전 추가 설명

버전 목록·상세와 구성 항목 응답에 `additionalDescription`을 포함합니다. 각 구성 항목에도 해당 행의 `updatedAt`, `updatedBy`를 반환합니다. 확정 당시의 `description`과 `changeNote`는 유지합니다.

- 버전 전체는 `PUT /api/datasets/{datasetId}/versions/{versionId}/additional-description`으로 저장합니다.
- 각 파일은 `PUT /api/datasets/{datasetId}/versions/{versionId}/{kind}/{entryId}/additional-description`으로 저장합니다. `kind`는 `images` 또는 `files`입니다.

활성 계정과 공간 멤버십, `dataset:version:read`, `dataset:version:create` 및 데이터셋 관리 권한이 필요합니다. 요청은 `{"additionalDescription":"검토 완료","updatedAt":"2026-12-17T04:20:00.123456Z"}` 형식입니다. 대상 행을 읽었을 때의 ISO 시각을 정밀도 손실 없이 그대로 보냅니다. 두 값은 필수이며 설명은 최대 2,000자입니다. 빈 문자열 또는 공백만 보내면 설명을 지웁니다.

성공 시 200과 `additionalDescription`(삭제 시 null), 새 `updatedAt`, `updatedBy`를 반환합니다. 유효하지 않은 입력은 400, 인증 실패는 401, 권한 부족은 403, 대상 부재는 404입니다. 수정 시각이 다르면 저장하지 않고 409를 반환합니다. 새로고침 후 최신 내용을 확인해야 합니다.

## 데이터셋 라벨 버전

기본 경로는 `/api/datasets/{datasetId}/versions/{versionId}/label-versions`입니다. 조회에는 `dataset:version:read`와 활성 워크스페이스 멤버십이 필요합니다. 생성에는 조회 조건에 더해 `dataset:version:create`와 데이터셋 관리 권한이 필요합니다.

| 메서드 | 경로 | 성공 응답 |
|---|---|---|
| GET | 기본 경로 | 200, `{labelVersionId, versionNumber, name, createdAt}` 목록 (최신 순) |
| GET | 기본 경로 + `/{labelVersionId}` | 200, `{version, labels, images, settings, labelSetId}` |
| POST | 기본 경로 | 201, 새 버전 헤더 |
| PUT | 기본 경로 + `/{labelVersionId}` | 200, 덮어쓴 버전의 기존 헤더 |
| DELETE | 기본 경로 + `/{labelVersionId}` | 204 |

생성 요청은 `{name, labels, images, settings, labelSetId}`입니다. `labels`는 라벨 이름 배열이며, `images`는 `{imageId, attributesJson, labels}` 배열입니다. 이미지 안의 `labels`는 `{name, attributesJson}` 배열입니다. 버전 및 라벨 이름은 앞뒤 공백 없이 1~200자이며, 라벨 정의와 이미지별 부여 라벨에는 중복을 허용하지 않습니다. 두 수준의 `attributesJson`에는 JSON 객체를 담은 문자열 또는 null을 사용합니다. 요청에 생략된 기준 버전 이미지는 속성 null과 빈 라벨 배열로 보존됩니다.

PUT은 `{labels, images, settings, labelSetId}`로 같은 버전의 전체 편집 결과를 덮어쓰며 생성과 같은 권한이 필요합니다. ID, 번호, 이름과 생성 시각을 유지합니다. 잘못된 이름·속성·매핑이나 기준 버전 외 이미지는 400, 권한 부족은 403, 접근 가능한 데이터셋의 버전이 없거나 삭제된 경우와 라벨 버전이 없으면 404입니다. [ADR-066](../decisions/ADR-066-overwrite-label-version.md)

DELETE는 `dataset:item:delete`와 데이터셋 관리 권한으로 해당 라벨 버전에 삭제 표시를 적용합니다. 이미 삭제했거나 존재하지 않는 라벨 버전은 404입니다. 삭제된 버전은 조회·저장·신규 학습 대상에서 제외되며 기존 학습 실행과 접수 시점의 라벨 복사본은 보존됩니다. [ADR-078](../decisions/ADR-078-label-version-deletion.md)

`labelSetId`는 마지막으로 불러온 라벨셋 ID입니다. 같은 데이터셋에 해당 ID가 없으면 400입니다. 생략하거나 null을 보내면 POST는 연결 없이 생성하고 PUT은 기존 연결을 유지합니다. 상세 조회는 저장된 매핑과 설정을 그대로 반환합니다. [ADR-077](../decisions/ADR-077-remember-label-set.md)

상세 응답과 저장 요청의 `settings`는 [라벨셋](#데이터셋-라벨셋)과 같은 구조입니다. 기본값은 화면에서 채워 전송합니다. 부여된 라벨마다 필수값 누락, 타입 불일치, 선택지 밖의 값은 400입니다. 정의에 없는 기존 속성 키는 허용합니다.

## 데이터셋 라벨셋

기본 경로는 `/api/datasets/{datasetId}/label-sets`입니다. 조회에는 `dataset:version:read`와 활성 워크스페이스 멤버십이 필요합니다. 생성·수정에는 조회 조건에 더해 `dataset:version:create`와 데이터셋 관리 권한이 필요합니다.

| 메서드 | 경로 | 성공 응답 |
|---|---|---|
| GET | 기본 경로 | 200, `{labelSetId, name, labels, settings}` 목록 |
| POST | 기본 경로 | 201, 생성한 라벨셋 |
| PUT | 기본 경로 + `/{labelSetId}` | 200, 수정한 라벨셋 |

생성·수정 요청은 `{name, labels, settings}`를 받습니다. 각 이름은 앞뒤 공백 없이 1~200자이며 라벨 목록은 중복 없는 하나 이상의 이름을 담습니다. 잘못된 요청은 400, 권한 부족은 403, 해당 데이터셋의 수정 대상이 없으면 404, 데이터셋 내 라벨셋 이름 중복은 409입니다.

`settings`는 라벨명을 키로 갖는 객체이며 생략하면 빈 설정으로 저장합니다. 각 값은 `{displayName, color, description, attributes}`입니다. 색상은 `#RRGGBB`, 표시 이름은 최대 200자입니다. 속성 정의 배열은 `{name, type, options, defaultValue, required}`로 구성합니다. 이름은 라벨 안에서 고유하며 타입은 `TEXT`, `NUMBER`, `SELECT`, `BOOLEAN`입니다. 단일 선택은 중복 없는 선택지 배열이 필요하며 다른 타입은 빈 배열입니다. 기본값은 해당 타입을 표현하는 문자열 또는 null이고 필수 여부는 불리언입니다. [ADR-075](../decisions/ADR-075-label-settings.md)

## 과거 버전으로 편집 시작 — 2026-11-23

### 데이터셋 버전 편집본

화면은 편집본 ID별 API를 사용합니다. `GET /api/datasets/{datasetId}/versions/drafts`는 접근 가능한 데이터셋의 편집본 목록을 반환합니다. 각 항목은 `draftId`, `workingDatasetId`, `baseVersionId`, `name`, `changeNote`, 현재 활성 파일 개수(`imageCount`, `fileCount`), 생성자 정보(`creatorUserId`, `creatorUsername`)를 포함합니다. 생성·저장 응답의 단건 편집본에도 같은 필드를 반환합니다.

| 메서드·경로 | 기능 권한 | 동작 |
|---|---|---|
| POST /api/datasets/{datasetId}/versions/drafts | 버전 생성 및 데이터셋 관리 | 빈 최초 편집본 생성 201. 본문 `{changeNote}`에서 설명은 선택이며 최대 2,000자 |
| POST /api/datasets/{datasetId}/versions/{versionId}/drafts | 버전 복원·조회 및 데이터셋 관리 | 독립 편집본 생성 201. 선택 `name` 최대 200자 |
| PUT /api/datasets/{datasetId}/versions/drafts/{draftId} | 버전 생성 및 데이터셋 관리 | `name`, `changeNote` 저장 200 |
| POST /api/datasets/{datasetId}/versions/drafts/{draftId}/publish | 버전 생성 및 데이터셋 관리 | 해당 편집본의 영구 스냅샷 생성 201 |

최초 편집본의 `baseVersionId`와 `baseVersionNumber`는 null입니다. 표시할 영구 버전이나 편집본이 이미 있으면 409입니다. 최초 생성과 중간 저장은 영구 버전을 생성하지 않습니다. 확정 시 원본 데이터셋의 이름·설명과 편집본의 파일 구성을 사용합니다.

편집 중 파일은 `workingDatasetId`와 기존 이미지·파일 API를 사용합니다. 아래 단일 편집본 계약은 기존 호출용입니다.

복원 요청이 성공하면 같은 트랜잭션에서 기준 버전 ID를 가진 공유 편집본을 기록합니다. 다른 기준 버전으로 복원하면 공유 편집본의 파일 구성과 변경 설명을 교체합니다.

| 메서드·경로 | 기능 권한 | 동작 |
|---|---|---|
| GET /api/datasets/{datasetId}/versions/draft | dataset:version:read 및 활성 공간 멤버십 | 편집본 메타데이터 200, 없음 204 |
| PUT /api/datasets/{datasetId}/versions/draft | dataset:version:create 및 데이터셋 관리 조건 | 변경 설명 저장 200, 편집본 없음 404, 최대 길이 초과 400 |

PUT 본문의 `changeNote`는 선택이며 최대 2,000자입니다. 두 API의 200 응답은 `datasetId`, `baseVersionId`, `changeNote`와 감사 시각·작업자를 포함합니다. 파일 구성 조회와 변경은 기존 편집본 API를 사용합니다. 영구 버전 확정 시 같은 트랜잭션에서 편집본 메타데이터를 제거합니다.

### POST /api/datasets/{datasetId}/versions/{versionId}/restore

본문 없이 호출합니다. dataset:version:restore와 dataset:version:read, ACTIVE 공간의 ACTIVE 멤버십, 기존 데이터셋 관리 범위(공간 OWNER·ADMIN 또는 생성자)를 모두 충족해야 합니다. 이 권한은 이미지와 데이터 파일 전체의 현재 편집본 교체를 허용하는 별도 권한입니다.

성공은 200이며 기준 DatasetVersion 메타데이터를 반환합니다. 반환 ID는 선택한 기존 버전의 ID이며 새 버전이 아닙니다. 현재 저장된 편집본을 기준 버전의 전체 이미지·데이터 파일 구성 및 데이터셋 이름·설명으로 교체합니다. 현재에만 있는 항목은 논리 삭제하고 과거 파일 ID를 재활성화하며 당시 파일 설명을 적용합니다. 빈 기준 버전은 현재 파일 목록을 비웁니다. 바이트·저장 경로·확정 버전·버전 구성은 변경하지 않습니다.

기준 실파일의 존재·읽기 가능·크기를 먼저 확인합니다. 같은 데이터셋 행 잠금으로 파일 수정·버전 생성과 직렬화하고, 현재 목록 제외·기준 구성 활성화·메타데이터·작업 이력을 한 트랜잭션으로 갱신합니다. 검사나 DB 처리가 실패하면 현재 편집본을 유지합니다. 실제 파일 내용의 별도 체크섬 검증은 하지 않습니다.

401은 인증 오류, 403은 권한·멤버십·관리 범위 위반, 404는 접근 가능한 데이터셋에 해당 기준 버전 없음, 409는 기준 실파일 누락·크기 불일치 등 적용 불가입니다. 그 밖의 DB 장애는 5xx입니다. 다른 데이터셋의 버전을 가져오는 기능은 없습니다.

적용만으로 버전을 만들지 않습니다. 이미지/데이터 파일 관리 탭에서 편집하고 기존 POST /versions로 확정하면 최대 버전 번호+1을 발급합니다. v9까지 있는 데이터셋에서 v5를 적용하고 수정하면 다음 생성 버전은 v10입니다. base_version_id는 저장하지 않습니다.

공유된 편집본을 변경하므로 미확정 변경을 보존하려면 먼저 버전을 생성해야 합니다. UI는 확인창·적용 중 중복 클릭/탭 전환 차단·실패 안내를 제공하며 네트워크 오류 시 자동 재시도하지 않습니다. 완료 기록은 기존 이미지·파일 UPDATE/DELETE 이력과 데이터셋 수정 감사 값으로 남깁니다. 반복 적용은 다시 작업 이력을 남길 수 있습니다.

## 스테이지 정의 편집 — 2026-11-30

프로세서는 개별 플러그인 처리 기능, 스테이지는 프로세서 흐름, 파이프라인은 스테이지 흐름입니다. 이번 API는 스테이지 정의만 관리하며 실행하지 않습니다. 계약 예시 JSON은 [정의 저장 제안서](../plans/backend/pipeline-flow-persistence-design.md#7-전송-json과-매핑-예시), 물리 구조는 [테이블 정의](../db-schema/tables/stage/README.md)를 따릅니다.

| 메서드·경로 | 요청 | 응답·권한 |
|---|---|---|
| GET /api/stages?workspaceId={id} | 공간 ID | StageRow 배열, read |
| GET /api/stages/processors?workspaceId={id} | 공간 ID | 공개 프로세서 버전·이름·기본 매개변수·입출력 포트 배열, read |
| POST /api/stages | workspaceId, name(필수 200자), description(선택 2000자) | 201, 빈 DRAFT v1의 Detail, create |
| GET /api/stages/{stageId} | 없음 | 최신 버전 Detail, read |
| GET /api/stages/{stageId}/versions/{versionId} | 없음 | 지정 버전 Detail, read |
| PUT /api/stages/{stageId}/versions/{versionId}/definition | schemaVersion=1, expectedRevision, viewport, inputs, processorNodes, processorEdges, inputBindings, outputs | 전체 정의 원자적 저장 후 Detail, update |
| POST /api/stages/{stageId}/versions/{versionId}/publish | expectedRevision | 공개·고정 후 Detail, publish |
| POST /api/stages/{stageId}/versions | baseVersionId(공개 버전) | 201, 다음 번호 DRAFT Detail, update |

권한의 전체 이름은 `stage:definition:{read|create|update|publish}`입니다. 모든 동작은 활성 공간 멤버십이 필요합니다. 변경·공개는 생성자 또는 공간 소유자/ADMIN이어야 합니다. 프로세서 카탈로그 등록 API는 제공하지 않습니다.

Detail은 `stage`, `version`, `versions`, `canManage`, `definition`입니다. version에 stageVersionId·versionNo·status·revision이 있고 definition.expectedRevision은 현재 revision입니다. create 직후 revision=0, 저장·공개 시 1 증가합니다. 공개 버전 수정과 revision 불일치, 기존 DRAFT가 있는 상태에서 새 작성본 생성은 409입니다. 인증 없음 401, 권한·공간·관리 범위 실패 403, 대상 없음 404, 그래프·문자열·좌표·필수 입력 오류 400입니다. 400/404/409 본문의 message는 사용자 안내입니다.

작성본은 빈 그래프·미연결 필수 입력·최종 출력 생략이 가능합니다. 출력 행을 지정했다면 실제 프로세서 출력을 참조해야 합니다. 공개에는 하나 이상의 노드·최종 출력과 모든 필수 연결이 필요합니다. 입력당 공급원 하나, 동일 공간·포트 소속, DAG 규칙은 서버에서 검증합니다. JSON 파라미터는 객체여야 하며 플러그인별 매개변수 스키마·실파일 내용 검사는 후속입니다. 실행 결과 아티팩트 ID는 정의 저장 응답에 없습니다.

## 파이프라인 정의 편집 — 2026-11-30

| 메서드·경로 | 요청 | 응답·권한 |
|---|---|---|
| GET /api/pipelines?workspaceId={id} | 공간 ID | PipelineRow 배열, read |
| GET /api/pipelines/stages?workspaceId={id} | 공간 ID | 같은 공간의 공개 스테이지 버전·외부 포트 배열, read |
| POST /api/pipelines | workspaceId, name(필수 200자), description(선택 2000자) | 201, 빈 DRAFT v1 Detail, create |
| GET /api/pipelines/{pipelineId} | 없음 | 최신 버전 Detail, read |
| GET /api/pipelines/{pipelineId}/versions/{versionId} | 없음 | 지정 버전 Detail, read |
| PUT /api/pipelines/{pipelineId}/versions/{versionId}/definition | schemaVersion=1, expectedRevision, viewport, inputs, stageNodes, stageEdges, inputBindings, outputs | 전체 정의 저장 후 Detail, update |
| POST /api/pipelines/{pipelineId}/versions/{versionId}/publish | expectedRevision | 공개·고정 후 Detail, publish |
| POST /api/pipelines/{pipelineId}/versions | baseVersionId | 201, 공개 버전을 복사한 다음 DRAFT Detail, update |

파이프라인에서 ‘이 버전으로 편집’을 누르면 기존 작성본 유무와 관계없이 지정한 공개 버전의 전체 구성을 새 작성본에 즉시 복제합니다. 이후 저장은 해당 작성본 ID와 revision을 사용합니다.

버전별 설명은 `version.description`으로 반환합니다. v1은 파이프라인 설명을, 이후 작성본은 복제한 공개 버전의 설명을 초기값으로 사용합니다. 작성본 정의 저장 시 `versionDescription`에 최대 2,000자를 전달합니다. 생략하거나 null이면 기존 설명을 유지하며 빈 문자열이면 지웁니다. 파이프라인 기본 설명은 유지합니다.

전체 권한명은 `pipeline:definition:{read|create|update|publish}`입니다. 모든 경로는 활성 공간 멤버십이 필요하며 수정·공개·새 작성본은 생성자 또는 공간 소유자/ADMIN으로 제한합니다. 하위 스테이지 편집에는 별도 stage 권한이 필요합니다.

Detail은 pipeline, version, versions, canManage, definition입니다. version은 pipelineVersionId·versionNo·status·revision을 포함합니다. stage 카탈로그 항목은 stageId·stageVersionId·name·versionNo·inputs·outputs이며 각 포트는 portId·portName·required입니다. required는 스테이지 외부 입력에 연결된 필수 프로세서 입력이 하나 이상 존재하는지로 계산합니다.

정의 JSON은 스테이지 계약의 processorNodes/processorVersionId/processorEdges를 stageNodes/stageVersionId/stageEdges로 바꾸며 연결 키는 sourceStageNodeKey·targetStageNodeKey입니다. 노드에는 key·stageVersionId·label·position만 있고 내부 매개변수 덮어쓰기는 없습니다. 외부 입력과 출력은 기존 이름 있는 포트 구조를 사용합니다. 출력은 어느 스테이지 출력이든 참조할 수 있으며 실파일을 생성하지 않습니다.

저장은 빈 그래프·미연결 필수 입력·출력 생략을 허용합니다. 지정한 출력에는 올바른 공급원이 필요합니다. 공개에는 노드·출력 하나 이상과 모든 필수 입력, 사용되는 외부 입력이 필요합니다. 순환·자기 연결·공급원 중복·다른 공간/작성 중 스테이지·포트 소속 오류는 400입니다. 401/403/404와 공개 수정·revision 충돌·이미 열린 작성본에 대한 409는 스테이지 계약과 같습니다. 400/404/409 응답에는 안내 message가 있습니다. 실제 실행 접수 API는 이번에 추가하지 않았습니다.

## 스테이지 실행 — 2026-12-01

| 메서드·경로 | 요청 | 결과·권한 |
|---|---|---|
| POST /api/stages/{stageId}/versions/{versionId}/runs | 아래 inputs 바인딩 | 접수 후 202 Detail과 Location, stage:execution:run 및 stage:execution:read |
| GET /api/stages/{stageId}/runs | 없음 | RunRow 배열, stage:execution:read |
| GET /api/stages/runs/{runId} | 없음 | Detail과 제한된 로그, stage:execution:read |

```json
{
  "inputs": {
    "images": {"artifactId": "available-image-artifact-id"},
    "model": {"artifactId": "available-artifact-id"}
  }
}
```

이름은 공개 스테이지의 외부 입력 이름입니다. 각 값은 AVAILABLE artifactId만 지정합니다. 데이터셋과 라벨 버전은 학습·추론 업무 API에서 아티팩트로 준비합니다. 필수 외부 입력을 생략하거나 알 수 없는 이름을 주면 400입니다. 스테이지는 PUBLISHED여야 하며 작성본은 409입니다. 서버에 등록된 PYTHON_SCRIPT·계약 2·배포물·런타임만 허용하고 임의 스크립트 경로와 실행 명령은 받지 않습니다.

실행은 stage:definition:read와 pipeline:artifact:read/create/update도 필요합니다. 데이터셋 입력은 dataset:version:read를 추가로 검사합니다. 같은 공간의 활성 멤버십과 AVAILABLE 아티팩트를 요구합니다. 실행 권한이 있으면 공간 내 다른 생성자의 공개 스테이지도 실행할 수 있습니다. 각 프로세서의 실행과 결과 게시 전에 최초 요청자의 현재 DB 권한을 재확인합니다. 권한 회수로 중단되면 `PERMISSION_DENIED`를 기록합니다. 조회 권한이나 멤버십을 잃으면 상세 응답을 반환하지 않습니다.

Detail은 run, inputs, processors, attempts, attemptInputs, attemptOutputs, outputs입니다. 정의·노드·포트·실제 아티팩트 ID와 합성 parametersJson, 종료 코드·오류·stdoutText/stderrText를 포함합니다. 출력을 복제해 응답에 넣지 않고 확정 아티팩트 ID로 반환합니다. 아티팩트 접근은 기존 내부 ArtifactService 경계를 유지합니다.

접수 전 인증·권한·공간 실패는 401/403, 대상 없음은 404, 입력·배포물 계약 오류는 400입니다. 접수 후 GET으로 run.status를 조회합니다. 시간 초과 시 attempts[].status=TIMED_OUT입니다. 전체 성공 시에만 stage_run_output을 노출하며 이전 성공 프로세서의 중간 출력은 별도 attemptOutputs에 남습니다.

접수 후 HTTP 연결을 유지하지 않습니다. 통신이 끊겨 접수 결과가 불명확하면 실행 목록을 확인합니다. GPU 실행 복구와 제한은 [ADR-112](../decisions/ADR-112-stage-execution-ownership.md)를 따릅니다. CPU 전용 장애 복구와 취소 API는 제공하지 않습니다.

### 스테이지 병렬 실행 변경 — 2026-12-02

실행 API의 요청·응답은 유지하며 내부 프로세서 실행을 동일 서버의 조정자가 병렬 처리합니다. 직접 선행 노드의 출력 확정이 모두 끝나면 후속 노드를 제출합니다. 동시 실행 한도는 서버/JVM 전체 기본 2개이고 max-parallel-processors=1이면 순차 동작입니다. 완료까지 HTTP 요청을 유지합니다.

실패가 확인되면 새 노드 제출을 멈추고 이미 제출한 형제 작업의 완료·시간 초과를 기다린 후 FAILED를 반환합니다. 프로세서의 WAITING에는 실행기 큐 대기도 포함됩니다. 최종 출력은 전체 성공 때만 공개합니다. 실제 계약·검증은 [조정자 구현](../plans/backend/python-plugin-stage-design.md#서버-내-병렬-조정자--2026-12-02)을 따릅니다.

## 프로세서 매니페스트 등록 — 2026-12-04

배포물의 `manifest.yaml` 최상위에 선택 항목 `gpuRequired: true`를 선언하면 해당 버전에 GPU 사용이 필수로 기록됩니다. 생략하면 `false`입니다. 문자열이나 null은 등록 시 HTTP 400으로 거절합니다. GPU 작업은 장치가 확보될 때까지 저장된 대기 기한 내에서 예약을 시도합니다.

```http
POST /api/processors/register
```

```json
{
  "workspaceId": "workspace-id",
  "codeRef": "image-rotate-v2",
  "runtimeRef": "image-python-v1"
}
```

processor:catalog:register 권한과 해당 공간의 활성 소유자/ADMIN이 필요합니다. codeRef는 app.stage-execution.plugin-root 아래의 상대 디렉터리(예: `local/image-rotate-v1`, 최대 500자)입니다. 구분자는 /이며 절대경로, 역슬래시, 빈 구간, . 및 .. 구간, 루트 밖으로 연결되는 경로는 거부합니다. YAML 본문은 받지 않습니다. 최상위 manifest.yaml의 필드는 [매니페스트 계약](../plans/backend/python-plugin-stage-design.md#모듈-매니페스트-등록--2026-12-04)을 따릅니다.

runtimeRef는 필수이며 서버에 등록된 실행 환경이어야 합니다. 이 값을 DB processor_version.runtime_ref에 저장합니다. 매니페스트의 runtimeRef는 선택적인 힌트로 읽지만 저장·실행에 사용하지 않습니다. 누락되거나 잘못된 요청 값을 파일 값으로 대체하지 않습니다.

성공은 201이며 processorId·processorVersionId(UUID), moduleId·familyId·name·moduleVersion·versionNo·runtimeRef를 반환합니다. 공개된 프로세서 버전과 포트·기본 매개변수를 한 트랜잭션으로 등록합니다. 기존 계열의 표시 이름·설명은 갱신할 수 있으나 기존 버전의 실행 정보는 덮어쓰지 않습니다.

같은 공간에서 이미 등록한 moduleId 또는 같은 계열의 moduleVersion은 409입니다. 형식·코드 배포·진입점·환경 오류는 400, 미인증은 401, 기능 권한·공간 운영 범위 실패는 403입니다. 실행·조회용 UUID와 패키지 모듈 ID는 별개이며, 같은 패키지를 여러 공간에 등록할 수 있습니다. 기존 스테이지 포트 조회 API 계약은 유지합니다.

등록 매니페스트는 현재 contractVersion: "2"를 사용합니다. 입출력 포트의 name·description과 required를 선언하고 출력 required는 constraints_json에 저장합니다. required=true 출력은 파일 하나 이상, false는 빈 목록을 허용하되 모든 출력 키가 필요합니다. 실행 응답에서 빈 선택 출력은 artifactId나 출력 행을 생성하지 않습니다. 상세 내부 호출 규약은 [공통 실행 계약](../plans/backend/python-plugin-stage-design.md#파이썬-공통-실행-계약-2)을 따릅니다.

## 모델 학습 — 2026-12-31

| API | 권한 | 응답 |
|---|---|---|
| GET /api/model-training/stages?workspaceId={id} | model:training:run 및 stage:definition:read | 같은 공간의 호환 공개 스테이지 목록 |
| GET /api/model-training/artifacts?workspaceId={id} | model:training:run 및 pipeline:artifact:read | 같은 공간의 AVAILABLE 아티팩트 |
| POST /api/model-training/runs | model:training:run 및 아래 실행 권한 | 202 Item, 비동기 접수 |
| GET /api/model-training/runs?workspaceId={id} | model:training:read | 최신 접수순 Item 목록 |
| GET /api/model-training/runs/{id} | model:training:read | Detail |
| GET /api/model-training/runs/{id}/lineage | model:training:read 및 아래 계통 조회 권한 | TrainingLineage |
| GET /api/model-training/runs/{id}/artifacts/{artifactId}/files/{fileId} | model:training:read 및 기존 출력 읽기 권한 | 해당 실행의 출력 파일 다운로드 |

### 학습 실행 계통

`{id}`는 학습 실행 ID다. 워크스페이스 접근 권한과 `stage:execution:read`, `stage:definition:read`, `pipeline:artifact:read`가 필요하며 파이프라인 실행이면 `pipeline:definition:read`도 확인한다. 한 시점의 실행 기록을 다음 항목으로 반환한다.

- `pipeline`과 `stages`에는 정의 ID, 이름, 버전 ID와 번호, 실행 ID(`runId`), 상태와 시작·종료 시각이 있다. 스테이지에는 노드 ID와 표시 이름도 있다. 실제 시작 시각과 실행 ID 순으로 정렬한다.
- `processors`는 `stageRunId`로 소속을 구분하고 프로세서 정의·버전·노드·실행 ID, 이름, 상태, GPU 사용 여부를 포함한다. `attempts`는 `processorRunId`별 시도 ID·번호·상태·시각·종료 코드를 제공한다.
- `ports`는 `ownerType`(PIPELINE, STAGE, ATTEMPT), `ownerId`(해당 실행 또는 시도 ID), `output`(출력 여부), `portName`, `artifactId`의 목록이다. `artifacts`는 조회할 수 있는 아티팩트의 [계통 요약](#아티팩트-조회와-계통)이다. 중간 출력도 포함한다.
- 과거 단일 스테이지 학습은 `pipeline`이 null이며 직접 연결된 스테이지 실행만 제공한다. 실행 연결 전에는 목록이 비어 있다.

### 공개 파이프라인 학습 접수

`POST /api/model-training/runs`에 다음과 같이 전달합니다. 예시는 validation 입력도 선언한 공개 버전입니다.

```json
{
  "workspaceId": "space-id", "name": "분류 모델", "useGpu": false,
  "pipelineVersionId": "published-pipeline-version-id",
  "inputs": {
    "images": {"source":"dataset","datasetId":"d","versionId":"v","kind":"images"},
    "labels": {"source":"labels","datasetId":"d","versionId":"v","labelVersionId":"l"},
    "validation": {"source":"artifact","artifactId":"a"}
  }
}
```

입력 키는 선택한 공개 버전의 전체 입력명과 일치해야 합니다. images·labels 입력과 model 출력이 필요합니다. 각 입력은 독립적으로 원본을 지정합니다. dataset의 kind는 images, files, both 중 하나이며 both는 같은 버전의 두 종류를 하나의 아티팩트에 담습니다. labels는 접수 시 복사하고 artifact는 사용 가능한 기존 ID를 유지합니다. 데이터셋과 라벨에는 dataset:version:read 권한이 필요합니다.

202 응답의 run.runId로 이력을 조회합니다. Item은 pipelineName, pipelineVersionNumber, run.pipelineVersionId를 포함합니다. 준비 중에는 PREPARING이며 파이프라인 접수 후 run.pipelineRunId가 채워집니다. 상세 inputs에서 portName, source, 원본 ID, kind, artifactId를 확인합니다. 변환 전 artifactId는 null입니다. stageRunId와 execution은 model 출력의 원본 스테이지를 가리킵니다. 파이프라인 실행 API는 그대로 포트별 아티팩트 ID만 받습니다.

### 기존 스테이지 기반 접수

```json
{
  "workspaceId": "space-id", "name": "모델 학습",
  "datasetId": "dataset-id", "datasetVersionId": "image-version-id",
  "labelVersionId": "related-label-version-id", "stageVersionId": "published-stage-version-id"
}
```

name은 생략 시 모델 학습, 지정 시 공백 제거 후 1~200자입니다. 이미지는 같은 공간의 고정 데이터셋 버전이어야 하며 labelVersionId가 정확히 그 버전에 속해야 합니다. 라벨 관계는 기존 /api/datasets/{datasetId}/versions/{versionId}/label-versions 조회를 재사용합니다. 모든 이미지에 최소 한 라벨이 필요합니다. 공개 스테이지 외부 입력은 images/labels 두 개이고 model 출력이 있어야 합니다. 조회 항목은 stageId/stageVersionId/name/versionNumber입니다. 학습과 파이프라인 접수에서 useGpu=false는 CPU 전용입니다. true는 GPU 사용을 허용하며 기본값(생략 또는 null)과 마찬가지로 매니페스트의 gpuRequired가 true인 프로세서만 GPU를 사용합니다. run.useGpu는 접수한 정책을 그대로 반환합니다. 서버는 device 등 매개변수를 장치에 따라 변경하지 않습니다. CPU 전용 실행에서 플러그인이 CUDA를 요구하면 프로세서 설정을 수정해야 합니다.

학습 이력의 run.pipelineRunId는 입력 준비가 끝나고 파이프라인 접수가 커밋되면 채워집니다. 접수 전과 이전 방식의 이력에서는 null입니다. run.stageRunId는 스테이지 로그 조회에 사용합니다. 새 학습의 파일은 파이프라인 출력에서 가져옵니다.

실행은 stage:execution:run/read, stage:definition:read, dataset:version:read, pipeline:artifact:read/create/update, pipeline:definition:read도 확인합니다. 최초 생성에는 pipeline:definition:create, 새 버전 작성과 공개에는 pipeline:definition:update 및 pipeline:definition:publish 권한이 필요합니다. 실제 실행은 사용자 인증 컨텍스트를 전달해 기존 서비스 권한을 적용합니다. 이력은 활성 공간 멤버만 접근하며 상세의 스테이지 결과·파일은 기존 stage:execution:read와 pipeline:artifact:read 검사도 거칩니다.

Item은 run(접수·입력·상태·시각·감사 필드), datasetName/datasetVersionNumber/labelName/labelVersionNumber/stageName/stageVersionNumber입니다. run의 상태는 QUEUED/RUNNING/SUCCEEDED/FAILED이고 labelArtifactId는 접수 시점 라벨 복사본입니다. 실행이 빠르면 접수 응답 시 이미 RUNNING 또는 종료 상태일 수 있습니다. 같은 입력으로 재접수하면 다른 실행이 생성됩니다.

Detail은 item, execution(기존 StageExecution.Detail 또는 아직 실행 결과가 없으면 null), files입니다. files 항목은 portName/artifactId/fileId/name/sizeBytes입니다. 다운로드는 해당 run의 최종 출력 artifactId에 한정하며 attachment·no-store 응답입니다. 저장소 경로는 노출하지 않습니다.

필수값·미입력 라벨·작성본/비호환 스테이지는 400, 잘못된 라벨 버전 관계·없는 실행은 404, 미인증 401, 권한·다른 공간 접근은 403입니다. 실행 중 오류는 이력의 FAILED/error와 실행 로그에 기록합니다. 큐와 진행 작업은 현재 JVM에서 관리하며 서버 재시작 자동 복구·취소·중복 요청 제거는 없습니다.

스테이지 InputRef에는 선택적 kind=images 또는 files를 추가했습니다. 종류를 지정하면 해당 항목만 복사하고 internalName은 원본 상대 경로를 유지합니다. 생략하면 종전대로 두 종류와 images/ 또는 files/ 접두사를 유지합니다. 아티팩트 참조에 kind를 지정하면 거부합니다.

라벨 포트의 파일 규약은 [모델 학습 입력 복사본](../plans/backend/model-training-workflow.md#라벨-입력-복사본)을 따릅니다.

## 모델 추론

- `GET /api/model-inference/stages?workspaceId=...`: 같은 공간의 공개 스테이지 버전 목록. `[{stageId,stageVersionId,name,versionNumber,inputs:[{name,description,required}]}]`. 외부 포트가 연결된 프로세서 중 하나라도 required이면 필수다. 현재 별도 추론 타입 필터가 없으므로 공개 스테이지 전체를 제공한다.
- `GET /api/model-inference/artifacts?workspaceId=...`: 같은 공간의 AVAILABLE 아티팩트 목록. 기존 Artifact 필드(artifactId,dataType,description,createdAt 등).
- `POST /api/model-inference/runs`는 `{workspaceId,name,pipelineVersionId,useGpu,inputs:{포트명:InputRef}}`를 받아 HTTP 202와 Item을 반환한다. useGpu는 기본값(null), CPU 전용(false), GPU 허용(true) 중 선택한다. CPU 전용을 제외하면 GPU를 요청한 프로세서만 GPU를 사용한다. 매개변수는 자동으로 변경하지 않는다. 같은 공간의 공개 버전에 images·model 입력과 predictions 출력이 필요하며 외부 입력 전체를 지정한다. InputRef는 `{artifactId}`, `{datasetId,versionId,kind:"images"|"files"|"both"}` 또는 라벨 참조다. 기존 단일 스테이지 호출은 pipelineVersionId 대신 stageVersionId를 지정하며 선택 포트를 생략할 수 있다.
- `GET /api/model-inference/runs?workspaceId=...`: 접수 시각 역순 `Item[]`.
- `GET /api/model-inference/runs/{id}`: `Detail={item,inputs,execution,files}`. inputs에는 portName·displayName·고정 참조 및 감사 필드가 있다. execution은 기존 StageExecution.Detail 또는 NULL, files는 `{portName,artifactId,fileId,name,sizeBytes}[]`.
- `GET /api/model-inference/runs/{id}/artifacts/{artifactId}/files/{fileId}`: 해당 실행의 최종 출력만 첨부 파일로 다운로드한다.

`Item={run,stageName,stageVersionNumber,pipelineName,pipelineVersionNumber}`. run에 pipelineVersionId, pipelineRunId, useGpu를 추가한다. 상태는 QUEUED → PREPARING → RUNNING → SUCCEEDED 또는 FAILED다. 파이프라인 실행의 stageRunId와 execution은 predictions 출력 스테이지를 가리키며 해당 실행이 없으면 null이다. files는 파이프라인 최종 출력만 제공한다.

선택 목록/접수는 `model:inference:run`, 이력/상세/다운로드는 `model:inference:read`. 실제 하위 기능의 스테이지·아티팩트·데이터셋 권한도 필요하다. 모든 대상은 활성 공간 멤버십과 동일 공간 조건을 확인한다. 잘못된 필수/미정의 포트·입력 형식·미공개 스테이지는 400, 접근 거부는 403, 없는 실행·데이터셋 버전은 404. 형식 선언이 없는 외부 입력에 대해 모델·파일 내용의 의미적 호환성을 자동 판정하지 않는다.

## 실제 이미지 분류 모델과 결과

2026-12-15, [ADR-069](../decisions/ADR-069-image-classification-workflow.md).

- `GET /api/models?workspaceId=...`: 성공한 학습의 AVAILABLE model 출력 목록. `{artifactId,trainingRunId,name,datasetName,datasetVersionNumber,stageName,stageVersionNumber,createdAt}[]`. 이름은 학습 이름이다.
- `GET /api/models/{artifactId}`: `{item,metadata}`. metadata에는 제공된 경우 format, algorithm, classes, preprocessing, metrics만 담는다. 전체 가중치·학습 파일 목록은 전송하지 않는다. 모델 JSON이 없는 기존 사용자 정의 모델은 빈 메타데이터를 허용한다.
- 모델 조회는 `model:training:read` 또는 `model:inference:run`과 아티팩트 읽기 권한·공간 멤버십을 요구한다.
- `GET /api/model-inference/runs/{id}/results`: `{classes,images,metrics}`. images 행은 `{imagePort,imageId,imagePath,status,predictedClass,confidence,scores:[{label,confidence}],error}`다. 원본 경로를 접수 입력에 매핑하지 못하면 imageId는 NULL이다. 평가 잡은 images가 비고 metrics를 반환한다. 해당 표준 결과가 없는 기존 잡은 빈 배열/NULL을 반환한다.
- `GET /api/model-inference/runs/{id}/images/{port}/{imageId}`: 해당 잡의 실제 결과에 연결된 입력 원본 이미지. 이미지 MIME·no-store 응답. 관련 없는 ID는 404, 공간/원본 조회 권한 부족은 403이다.
- 결과·이미지 API는 `model:inference:read`와 기존 실행·아티팩트/데이터셋 읽기 권한을 유지한다. PNG/JPEG/GIF/BMP MIME의 원본을 지원한다. 잘못된 표준 결과나 5MB 초과 화면 JSON은 400이다.

추론 접수 InputRef에 평가 라벨용 `{datasetId,versionId,kind:"labels",labelVersionId}`를 추가한다. 공개 입력 포트의 필수/선택 규칙은 동일하다. 같은 이미지 버전의 라벨만 조회하고 업무 접수에서 labels.json/csv 아티팩트로 복사·고정한 뒤 기존 artifactId 참조로 저장한다. 기존 `{artifactId}`와 `{datasetId,versionId,kind:"images"|"files"}`는 유지한다. 직접 스테이지 실행 API에서 labelVersionId를 지정하면 400이며 업무 API를 사용해야 한다.

labels.json 이미지에 SHA-256 checksum이 추가된다. CSV 열은 유지한다. 모델/예측/지표의 세부 JSON 규약은 [이미지 분류 구현 기록](../plans/backend/model-classification-workflow.md#예측평가-규약)을 따른다. 기본 플러그인의 형식 검증을 범용 포트 타입 검증으로 해석하지 않는다.

## 파이프라인 실행 API — 2026-12-24

접수 커밋 후 첫 스테이지가 비동기로 생성되므로 202 응답의 `stages`가 비어 있을 수 있습니다. 이후 실행 상세에서 생성된 스테이지를 확인합니다.

| 메서드 | 경로 | 설명 |
|---|---|---|
| POST | /api/pipelines/{pipelineId}/versions/{versionId}/runs | 공개 버전 실행 접수. 선택 필드 useGpu가 false면 전체 CPU, true·생략·null이면 gpuRequired=true인 프로세서만 GPU 사용. 장치에 따른 매개변수 변경 없음. 202와 Location 반환 |
| GET | /api/pipelines/runs/{runId} | 실행 상태, 고정 입력, 스테이지와 확정 출력 조회 |

POST 본문은 `{"inputs":{"입력 이름":"AVAILABLE 아티팩트 ID"}}` 형식입니다. 실행에는 파이프라인 정의 조회와 기존 스테이지 실행 권한 및 활성 공간 멤버십이 필요합니다. 조회에는 스테이지 실행 조회 권한과 공간 멤버십이 필요합니다. [실행 결정](../decisions/ADR-113-pipeline-execution.md)을 따릅니다.

## 아티팩트 조회와 계통

활성 워크스페이스 멤버십과 pipeline:artifact:read가 필요하다. 실행, 정의, 학습, 추론, 데이터셋의 조회 권한에 따라 조인과 검색 범위를 제한한다. 파일 저장 경로는 반환하지 않는다.

- GET /api/artifacts는 workspaceId가 필수다. q, originType(TRAINING, INFERENCE, DATASET_VERSION, LABEL_VERSION, PROCESSOR_OUTPUT, IMPORT, UNKNOWN), dataType, schemaName, creator, from(포함), until(미포함), finalOnly, ids(쉼표 구분, 최대 100개), cursor, limit(기본 50, 최대 100)을 지원한다. 시각은 오프셋 포함 ISO 8601이다. AVAILABLE만 최신 생성 시각·ID 내림차순으로 반환한다. 응답은 items와 nextCursor다.
- GET /api/artifacts/{id}/provenance는 direction(upstream 기본, downstream), cursor, limit를 받는다. artifact는 원천·원본 버전·업무명·실행·시도·포트 요약이며 files는 파일 수와 총 바이트다. links는 한 단계의 시도·포트별 연결이다. 아직 출력이 없는 사용은 artifactId가 비어 있을 수 있다. nextCursor로 이어서 읽는다. fileCursor를 빈 문자열부터 지정하면 fileItems에 파일명·크기·체크섬을 포함하고 nextFileCursor로 이어서 읽는다.
- 학습·추론 실행 상세의 inputArtifacts는 실행 연결 후 확정된 포트명별 아티팩트 ID다. 준비 중에는 빈 객체를 반환한다. 업무별 기존 아티팩트 목록 API는 유지한다.
- 요약에는 권한 범위에서 pipelineId, stageId, processorId, processorRunId를 포함한다. 개별 상세와 ID 지정 조회에서 프로세서 출력의 유효 파일이 하나이면 fileName에 해당 이름을 반환한다.
