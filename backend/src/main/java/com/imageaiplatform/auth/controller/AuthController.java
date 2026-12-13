package com.imageaiplatform.auth.controller;

import com.imageaiplatform.auth.service.AuthService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    public record DeveloperResponse(Boolean developer) {}

    @GetMapping("/developer")
    public DeveloperResponse developer() {
        return new DeveloperResponse(authService.isDeveloper());
    }

    @PostMapping("/token")
    public TokenResponse issueToken(@Valid @RequestBody LoginRequest request) {
        try {
            AuthService.LoginResult result = authService.login(request.userId(), request.password());
            return new TokenResponse(result.token().value(), "Bearer", result.token().expiresIn(),
                    result.userKey(), result.userId(), result.username());
        } catch (BadCredentialsException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid user ID or password.");
        }
    }
}
