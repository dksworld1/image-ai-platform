package com.imageaiplatform.auth.controller;

import com.imageaiplatform.auth.service.AuthService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthService authService;
    private final boolean secureCookie;

    public AuthController(AuthService authService, @Value("${app.auth.secure-cookie}") boolean secureCookie) {
        this.secureCookie = secureCookie;
        this.authService = authService;
    }

    public record DeveloperResponse(Boolean developer) {}

    @GetMapping("/developer")
    public DeveloperResponse developer() {
        return new DeveloperResponse(authService.isDeveloper());
    }

    public record Preferences(@NotNull @Pattern(regexp = "DARK|LIGHT") String theme) {}

    @GetMapping("/preferences")
    public Preferences preferences() {
        return new Preferences(authService.getTheme());
    }

    @PutMapping("/preferences")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void savePreferences(@Valid @RequestBody Preferences preferences) {
        authService.saveTheme(preferences.theme());
    }

    @PostMapping("/token")
    public TokenResponse issueToken(@Valid @RequestBody LoginRequest request, HttpServletResponse response) {
        try {
            return issue(authService.login(request.userId(), request.password()), response);
        } catch (BadCredentialsException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid user ID or password.");
        }
    }

    @PostMapping("/refresh")
    public TokenResponse refresh(@RequestHeader("X-Session-Id") UUID sessionId,
            HttpServletRequest request, HttpServletResponse response) {
        try {
            return issue(authService.refresh(sessionId.toString(), token(request, sessionId)), response);
        } catch (BadCredentialsException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired refresh token.");
        }
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@RequestHeader("X-Session-Id") UUID sessionId,
            HttpServletRequest request, HttpServletResponse response) {
        authService.logout(sessionId.toString(), token(request, sessionId));
        setCookie(response, sessionId.toString(), "", 0);
    }

    private TokenResponse issue(AuthService.LoginResult result, HttpServletResponse response) {
        var session = result.session();
        Instant deadline = session.expiresAt().toInstant();
        setCookie(response, session.sessionId(), result.refreshToken(),
                Math.toIntExact(Math.max(0, deadline.getEpochSecond() - Instant.now().getEpochSecond())));
        response.setHeader("Cache-Control", "no-store");
        return new TokenResponse(result.token().value(), "Bearer", result.token().expiresIn(),
                result.userKey(), result.userId(), result.username(), session.sessionId(), deadline.toEpochMilli());
    }

    private String token(HttpServletRequest request, UUID sessionId) {
        if (request.getCookies() == null) return null;
        for (Cookie cookie : request.getCookies()) {
            if (cookie.getName().equals("refresh_" + sessionId)) return cookie.getValue();
        }
        return null;
    }

    private void setCookie(HttpServletResponse response, String sessionId, String value, int seconds) {
        var cookie = new Cookie("refresh_" + sessionId, value);
        cookie.setHttpOnly(true);
        cookie.setSecure(secureCookie);
        cookie.setAttribute("SameSite", "Strict");
        cookie.setPath("/api/auth");
        cookie.setMaxAge(seconds);
        response.addCookie(cookie);
    }
}
