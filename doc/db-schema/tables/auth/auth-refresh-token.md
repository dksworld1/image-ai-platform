# auth_refresh_token — 리프레시 토큰

테이블 정의서 · 구현 · 2026-12-15 · [ADR-070](../../../decisions/ADR-070-fixed-refresh-session.md)

app V41에서 생성한다. 로그인 세션당 한 행이며 모든 컬럼은 NOT NULL이다.

| 컬럼 | 타입 | 의미 |
|---|---|---|
| session_id | VARCHAR(36) | PK, 서버 발급 UUID |
| user_key | VARCHAR(100) | auth_user.user_key 참조, 계정 삭제 시 연쇄 삭제 |
| token_hash | VARCHAR(64) | 현재 난수의 SHA-256 16진수 |
| expires_at | TIMESTAMP WITH TIME ZONE | 최초 로그인 후 7일, 갱신 불가 |
| created_at, updated_at | TIMESTAMP WITH TIME ZONE | 발급·마지막 회전 시각 |
| created_by, updated_by | VARCHAR(100) | 해당 사용자 내부 키, 감사 FK 없음 |

갱신 시 session_id와 기존 token_hash가 일치하고 만료 전인 행만 수정한다. 로그아웃은 해당 행을 삭제하며 만료 행 정리에 idx_auth_refresh_expires를 사용한다. 별도 seed는 없다.
