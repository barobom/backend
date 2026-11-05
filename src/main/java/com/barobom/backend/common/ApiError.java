package com.barobom.backend.common;

/** Safe error envelope: no submitted credentials, SQL, or infrastructure details. */
public record ApiError(String code, String message, String requestId) { }
