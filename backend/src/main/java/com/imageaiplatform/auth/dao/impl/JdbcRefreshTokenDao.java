package com.imageaiplatform.auth.dao.impl;

import com.imageaiplatform.auth.dao.RefreshTokenDao;
import com.imageaiplatform.auth.domain.RefreshSession;
import java.time.OffsetDateTime;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcRefreshTokenDao implements RefreshTokenDao {
    private final JdbcTemplate jdbc;

    public JdbcRefreshTokenDao(@Qualifier("appDataSource") DataSource source) {
        jdbc = new JdbcTemplate(source);
    }

    @Override
    public void create(RefreshSession session, String hash, OffsetDateTime now) {
        jdbc.update("DELETE FROM auth_refresh_token WHERE expires_at <= ?", now);
        jdbc.update("""
                INSERT INTO auth_refresh_token
                    (session_id, user_key, token_hash, expires_at, created_at, updated_at, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, session.sessionId(), session.userKey(), hash, session.expiresAt(), now, now,
                session.userKey(), session.userKey());
    }

    @Override
    public RefreshSession rotate(String sessionId, String oldHash, String newHash, OffsetDateTime now) {
        int changed = jdbc.update("""
                UPDATE auth_refresh_token SET token_hash = ?, updated_at = ?, updated_by = user_key
                WHERE session_id = ? AND token_hash = ? AND expires_at > ?
                """, newHash, now, sessionId, oldHash, now);
        if (changed == 0) return null;
        return jdbc.queryForObject("SELECT user_key, expires_at FROM auth_refresh_token WHERE session_id = ?",
                (row, index) -> new RefreshSession(sessionId, row.getString("user_key"),
                        row.getObject("expires_at", OffsetDateTime.class)), sessionId);
    }

    @Override
    public void delete(String sessionId, String hash) {
        jdbc.update("DELETE FROM auth_refresh_token WHERE session_id = ? AND token_hash = ?", sessionId, hash);
    }
}
