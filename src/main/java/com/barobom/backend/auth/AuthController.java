package com.barobom.backend.auth;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

/** Patient registration, credential login, and the authenticated user's safe profile. */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final AuthService auth;
    public AuthController(AuthService auth) { this.auth = auth; }
    @PostMapping("/signup") @ResponseStatus(HttpStatus.CREATED)
    public AuthDtos.Account signup(@Valid @RequestBody AuthDtos.Signup input) { return auth.signup(input); }
    @PostMapping("/login")
    public AuthDtos.Token login(@Valid @RequestBody AuthDtos.Login input) { return auth.login(input); }
    @GetMapping("/me")
    public AuthDtos.Account me(@AuthenticationPrincipal Jwt jwt) { return auth.current(jwt.getSubject()); }
}
