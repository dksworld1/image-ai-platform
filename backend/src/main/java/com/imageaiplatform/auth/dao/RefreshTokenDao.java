package com.imageaiplatform.auth.dao;

import com.imageaiplatform.auth.domain.RefreshSession;
import java.time.OffsetDateTime;

public interface RefreshTokenDao {
    void create(RefreshSession session, String hash, OffsetDateTime now);
    RefreshSession rotate(String sessionId, String oldHash, String newHash, OffsetDateTime now);
    void delete(String sessionId, String hash);
}
