package com.rodrigosambade.formasverbais.web;

import com.sun.net.httpserver.Headers;

/**
 * Applies OWASP Top 10 defensive HTTP response headers consistently on every response,
 * including error pages and static assets.
 */
public final class SecurityHeaders {

    public static final String CSP_HTML =
            "default-src 'none'; "
            + "style-src 'self'; "
            + "img-src 'self' data:; "
            + "font-src 'self'; "
            + "connect-src 'self'; "
            + "script-src 'none'; "
            + "object-src 'none'; "
            + "frame-ancestors 'none'; "
            + "base-uri 'none'; "
            + "form-action 'self'";

    public static final String CSP_API =
            "default-src 'none'; frame-ancestors 'none'; base-uri 'none'";

    public static final String PERMISSIONS_POLICY =
            "geolocation=(), microphone=(), camera=(), payment=(), usb=(), interest-cohort=()";

    private SecurityHeaders() {
    }

    public static void applyCommon(Headers responseHeaders, boolean isHttpsRequest, boolean enableHsts) {
        responseHeaders.set("X-Content-Type-Options", "nosniff");
        responseHeaders.set("X-Frame-Options", "DENY");
        responseHeaders.set("Referrer-Policy", "no-referrer");
        responseHeaders.set("Permissions-Policy", PERMISSIONS_POLICY);
        responseHeaders.set("Cross-Origin-Resource-Policy", "same-origin");
        responseHeaders.set("Cross-Origin-Opener-Policy", "same-origin");
        responseHeaders.set("X-Permitted-Cross-Domain-Policies", "none");
        if (isHttpsRequest || enableHsts) {
            responseHeaders.set("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
        }
    }

    public static void applyHtml(Headers responseHeaders, boolean isHttpsRequest, boolean enableHsts) {
        applyCommon(responseHeaders, isHttpsRequest, enableHsts);
        responseHeaders.set("Content-Security-Policy", CSP_HTML);
        responseHeaders.set("Cache-Control", "no-store, max-age=0");
        responseHeaders.set("Pragma", "no-cache");
        responseHeaders.set("Content-Type", "text/html; charset=utf-8");
    }

    public static void applyJson(Headers responseHeaders, boolean isHttpsRequest, boolean enableHsts) {
        applyCommon(responseHeaders, isHttpsRequest, enableHsts);
        responseHeaders.set("Content-Security-Policy", CSP_API);
        responseHeaders.set("Cache-Control", "no-store, max-age=0");
        responseHeaders.set("Pragma", "no-cache");
        responseHeaders.set("Content-Type", "application/json; charset=utf-8");
    }

    public static void applyCss(Headers responseHeaders, boolean isHttpsRequest, boolean enableHsts) {
        applyCommon(responseHeaders, isHttpsRequest, enableHsts);
        responseHeaders.set("Content-Security-Policy", CSP_API);
        responseHeaders.set("Cache-Control", "public, max-age=86400");
        responseHeaders.set("Content-Type", "text/css; charset=utf-8");
    }

    public static void applyPlainError(Headers responseHeaders, boolean isHttpsRequest, boolean enableHsts) {
        applyCommon(responseHeaders, isHttpsRequest, enableHsts);
        responseHeaders.set("Content-Security-Policy", CSP_API);
        responseHeaders.set("Cache-Control", "no-store, max-age=0");
        responseHeaders.set("Content-Type", "text/plain; charset=utf-8");
    }
}
