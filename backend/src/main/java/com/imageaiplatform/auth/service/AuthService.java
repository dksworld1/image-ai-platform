package com.imageaiplatform.auth.service;

import com.imageaiplatform.auth.dao.AuthUserDao;
import com.imageaiplatform.auth.dao.RefreshTokenDao;
import com.imageaiplatform.auth.domain.AuthUser;
import com.imageaiplatform.auth.domain.RefreshSession;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    private final AuthUserDao authUserDao;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService jwtTokenService;
    private final RefreshTokenDao refreshTokens;
    private final Duration refreshTtl;
    private final SecureRandom random = new SecureRandom();

    public AuthService(AuthUserDao authUserDao, PasswordEncoder passwordEncoder, JwtTokenService jwtTokenService,
            RefreshTokenDao refreshTokens, @Value("${app.auth.refresh-token-ttl}") Duration refreshTtl) {
        this.refreshTokens = refreshTokens;
        this.refreshTtl = refreshTtl;
        this.authUserDao = authUserDao;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenService = jwtTokenService;
    }

    @Transactional("appTransactionManager")
    public LoginResult login(String userId, String password) {
        AuthUser user = authUserDao.findByUserId(userId);
        if (user == null || !Boolean.TRUE.equals(user.enabled()) || !passwordEncoder.matches(password, user.passwordHash())) {
            throw new BadCredentialsException("Invalid user ID or password.");
        }
        OffsetDateTime now = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        var session = new RefreshSession(UUID.randomUUID().toString(), user.userKey(), now.plus(refreshTtl));
        String token = newToken();
        refreshTokens.create(session, hash(token), now);
        return issue(user, session, token);
    }

    @Transactional("appTransactionManager")
    public LoginResult refresh(String sessionId, String token) {
        if (token == null) throw new BadCredentialsException("Missing refresh token.");
        String next = newToken();
        var session = refreshTokens.rotate(sessionId, hash(token), hash(next), OffsetDateTime.now());
        if (session == null) throw new BadCredentialsException("Invalid refresh token.");
        AuthUser user = authUserDao.findByUserKey(session.userKey());
        if (user == null || !Boolean.TRUE.equals(user.enabled())) throw new BadCredentialsException("Inactive account.");
        return issue(user, session, next);
    }

    public void logout(String sessionId, String token) {
        if (token != null) refreshTokens.delete(sessionId, hash(token));
    }

    private LoginResult issue(AuthUser user, RefreshSession session, String token) {
        var access = jwtTokenService.issue(user.userKey(), session.expiresAt().toInstant());
        if (access.expiresIn() <= 0) throw new BadCredentialsException("Expired session.");
        return new LoginResult(access, user.userKey(), user.userId(), user.username(), session, token);
    }

    private String newToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    public record IssuedToken(String value, Long expiresIn) {}

    public record LoginResult(IssuedToken token, String userKey, String userId, String username,
            RefreshSession session, String refreshToken) {}

    @PreAuthorize("@authorizationService.isActiveAccount()")
    public Boolean isDeveloper() {
        var userKey = SecurityContextHolder.getContext().getAuthentication().getName();
        return Boolean.TRUE.equals(authUserDao.isDeveloper(userKey));
    }

    @PreAuthorize("@authorizationService.isActiveAccount()")
    public String getTheme() {
        var userKey = SecurityContextHolder.getContext().getAuthentication().getName();
        var theme = authUserDao.findTheme(userKey);
        return theme == null ? "DARK" : theme;
    }

    @PreAuthorize("@authorizationService.isActiveAccount()")
    public void saveTheme(String theme) {
        var userKey = SecurityContextHolder.getContext().getAuthentication().getName();
        authUserDao.saveTheme(userKey, theme);
    }
}
