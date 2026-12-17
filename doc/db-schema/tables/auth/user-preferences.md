# `user_preferences` 테이블 정의

- 상태: 구현됨, 2026-12-17
- 데이터소스: `app` V43
- 사용 코드: `com.imageaiplatform.auth.dao.AuthUserDao`

| 컬럼 | 형식 | 기본값 | 설명 |
|---|---|---|---|
| `user_key` | VARCHAR(100) | 없음 | PK, [auth_user](auth-user.md)의 user_key 참조, 계정 삭제 시 연쇄 삭제 |
| `theme` | VARCHAR(5) | `DARK` | `ck_user_preferences_theme`으로 DARK와 LIGHT만 허용 |
| `created_at` | TIMESTAMP WITH TIME ZONE | CURRENT_TIMESTAMP | 생성 시각 |
| `updated_at` | TIMESTAMP WITH TIME ZONE | CURRENT_TIMESTAMP | 수정 시각 |
| `created_by` | VARCHAR(100) | '0' | 생성자 내부 키 |
| `updated_by` | VARCHAR(100) | '0' | 수정자 내부 키 |

모든 컬럼은 NOT NULL입니다. 계정별로 최대 한 행을 두며 최초 저장 시 생성합니다. [공통 규칙](../../schema-rules.md)에 따라 서버가 확인한 사용자 키를 기록하고 수정 시 생성 정보는 보존합니다.
