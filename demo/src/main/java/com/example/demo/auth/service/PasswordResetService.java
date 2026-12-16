package com.example.demo.auth.service;

public interface PasswordResetService {
    /** Emails a Reset link if the address belongs to an active account. Never says whether it does. */
    void request(String email, String clientIp);

    /** Sets a new password with the token of a Reset link and signs every session out. */
    void reset(String token, String newPassword, String clientIp);
}
