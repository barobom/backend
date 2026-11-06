package com.barobom.backend.security;

import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/** Hospital services must invoke this guard before accessing records scoped by a hospital identifier. */
@Component
public class HospitalAccess {
    public void requireOwnHospital(Jwt jwt, UUID requestedHospital) {
        if (!"HOSPITAL_ADMIN".equals(jwt.getClaimAsString("role"))
                || !requestedHospital.toString().equals(jwt.getClaimAsString("hospital_id"))) {
            throw new AccessDeniedException("Hospital scope mismatch");
        }
    }
}
