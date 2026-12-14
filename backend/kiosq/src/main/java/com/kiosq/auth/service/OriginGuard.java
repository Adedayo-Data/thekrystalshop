package com.kiosq.auth.service;

import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Protects the endpoints that act on the refresh cookie from cross-site requests. A browser always sends Origin on a
 * cross-origin POST, and a page on another site cannot change it. SameSite=Strict on the cookie is the first defence;
 * this check is the second.
 */
@Component
public class OriginGuard {

    private final String frontendOrigin;

    public OriginGuard(@Value("${kiosq.security.frontend-origin:}") String frontendOrigin) {
        this.frontendOrigin = frontendOrigin == null ? "" : frontendOrigin.trim().replaceAll("/+$", "");
    }

    /** Throws 403 unless the request comes from the configured frontend origin. */
    public void require(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        if (frontendOrigin.isEmpty() || origin == null || !origin.equals(frontendOrigin)) {
            throw new ApiException(ErrorCode.FORBIDDEN, "You are not allowed to do this");
        }
    }
}
