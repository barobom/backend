package com.barobom.backend.auth;

/** Server-controlled roles; public registration can only create a patient. */
public enum Role { PATIENT, HOSPITAL_ADMIN, SYSTEM_ADMIN }
