package com.kiosq.auth.dto;

/** Returned by admin login. */
public record AdminAuthResponse(String token, AdminProfile profile) {

    public static AdminAuthResponse of(String token, AdminProfile profile) {
        return new AdminAuthResponse(token, profile);
    }
}
