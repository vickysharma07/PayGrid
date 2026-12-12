package com.paygrid.kit;

public final class ApiException extends RuntimeException {
    public final int status;
    public final String code;

    public ApiException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static ApiException unauthorized() { return new ApiException(401, "unauthorized", "Authentication required"); }
    public static ApiException forbidden() { return new ApiException(403, "forbidden", "Not allowed"); }
    public static ApiException notFound() { return new ApiException(404, "not_found", "Resource not found"); }
    public static ApiException invalid(String msg) { return new ApiException(422, "invalid_request", msg); }
    public static ApiException conflict(String msg) { return new ApiException(409, "conflict", msg); }
}
