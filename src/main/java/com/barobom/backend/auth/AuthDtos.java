package com.barobom.backend.auth;

import jakarta.validation.constraints.*;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** Public authentication payloads deliberately omit role input and password hashes. */
public final class AuthDtos {
    private AuthDtos() { }
    public record Signup(@NotBlank @Email @Size(max = 254) String email,
            @Schema(format = "password", accessMode = Schema.AccessMode.WRITE_ONLY) @NotBlank @Size(min = 8, max = 72) String password,
            @NotBlank @Size(max = 50) String name) { }
    public record Login(@NotBlank @Email @Size(max = 254) String email,
            @Schema(format = "password", accessMode = Schema.AccessMode.WRITE_ONLY) @NotBlank @Size(max = 72) String password) { }
    public record Account(UUID id, String email, String name, Role role, UUID hospitalId) {
        public static Account from(UserAccount account) {
            return new Account(account.getId(), account.getEmail(), account.getName(),
                    account.getRole(), account.getHospitalId());
        }
    }
    public record Token(String accessToken, String tokenType, long expiresIn) { }
}
