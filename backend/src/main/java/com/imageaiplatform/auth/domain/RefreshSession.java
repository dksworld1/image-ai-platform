package com.imageaiplatform.auth.domain;

import java.time.OffsetDateTime;

public record RefreshSession(String sessionId, String userKey, OffsetDateTime expiresAt) {}
