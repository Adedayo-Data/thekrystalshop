package com.kiosq.auth.service;

import com.kiosq.auth.entity.LoginCode.Purpose;

/** Delivers a login code to an email address. The code and the address are never logged. */
public interface LoginCodeSender {

    /** Returns true when the mail provider accepted the message. */
    boolean send(String email, String code, Purpose purpose);
}
