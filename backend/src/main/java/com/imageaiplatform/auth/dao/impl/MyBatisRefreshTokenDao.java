package com.imageaiplatform.auth.dao.impl;

import com.imageaiplatform.auth.dao.RefreshTokenDao;
import com.imageaiplatform.auth.domain.RefreshSession;
import java.time.OffsetDateTime;
import java.util.Map;
import org.apache.ibatis.session.SqlSession;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Repository;

@Repository
public class MyBatisRefreshTokenDao implements RefreshTokenDao {
    private final SqlSession session;

    public MyBatisRefreshTokenDao(@Qualifier("appSqlSessionTemplate") SqlSession session) {
        this.session = session;
    }

    @Override
    public void create(RefreshSession token, String hash, OffsetDateTime now) {
        session.delete("refreshToken.expire", now);
        session.insert("refreshToken.create", Map.of("token", token, "hash", hash, "now", now));
    }

    @Override
    public RefreshSession rotate(String sessionId, String oldHash, String newHash, OffsetDateTime now) {
        int changed = session.update("refreshToken.rotate", Map.of(
                "id", sessionId, "oldHash", oldHash, "newHash", newHash, "now", now));
        return changed == 1 ? session.selectOne("refreshToken.find", sessionId) : null;
    }

    @Override
    public void delete(String sessionId, String hash) {
        session.delete("refreshToken.delete", Map.of("id", sessionId, "hash", hash));
    }
}
