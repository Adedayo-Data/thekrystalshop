package com.kiosq.auth.dto;

import com.kiosq.auth.entity.Admin;
import java.util.UUID;

/** The admin's own profile: id and email only. */
public record AdminProfile(UUID id, String email) {

    public static AdminProfile from(Admin a) {
        return new AdminProfile(a.getId(), a.getEmail());
    }
}
