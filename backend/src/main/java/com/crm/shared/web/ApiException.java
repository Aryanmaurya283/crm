package com.crm.shared.web;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * A failure the client can act on. Leaves the API as an RFC 9457 problem with a human-readable
 * {@code detail} and a stable machine-readable {@code code} the frontend can branch on.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final Map<String, Object> properties = new LinkedHashMap<>();

    public ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    /** Extra fields for the problem body, e.g. the id of the existing record a duplicate clashes with. */
    public Map<String, Object> getProperties() {
        return properties;
    }

    public ApiException with(String key, Object value) {
        if (value != null) {
            properties.put(key, value);
        }
        return this;
    }

    public static ApiException notFound(String what) {
        return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", what + " not found");
    }

    public static ApiException badRequest(String code, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, message);
    }

    public static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }

    public static ApiException forbidden(String message) {
        return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", message);
    }

    public static ApiException unauthorized(String code, String message) {
        return new ApiException(HttpStatus.UNAUTHORIZED, code, message);
    }

    /** The record changed since the client loaded it (optimistic locking). */
    public static ApiException staleVersion() {
        return conflict("STALE_VERSION", "Someone else changed this record. Reload it and try again.");
    }
}
