package com.imageaiplatform.auth.service;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class JwtTokenService {
    private final SecretKey signingKey;
    private final Duration ttl;

    public JwtTokenService(
            @Value("${app.auth.jwt.secret}") String secret,
            @Value("${app.auth.jwt.access-token-ttl:PT15M}") Duration ttl) {
        byte[] keyBytes = secret.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < 32) {
            throw new IllegalStateException("JWT_SECRET must contain at least 32 UTF-8 bytes.");
        }
        if (ttl.isZero() || ttl.isNegative()) {
            throw new IllegalStateException("JWT access token TTL must be positive.");
        }
        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
        this.ttl = ttl;
    }

    public AuthService.IssuedToken issue(String userKey) {
        return issue(userKey, Instant.MAX);
    }

    public AuthService.IssuedToken issue(String userKey, Instant deadline) {
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        Instant expiresAt = now.plus(ttl);
        if (expiresAt.isAfter(deadline)) expiresAt = deadline;
        String token = Jwts.builder()
                .subject(userKey)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();
        return new AuthService.IssuedToken(token, Duration.between(now, expiresAt).toSeconds());
    }

    public String parseSubject(String token) {
        return Jwts.parser().verifyWith(signingKey).build().parseSignedClaims(token).getPayload().getSubject();
    }
}
