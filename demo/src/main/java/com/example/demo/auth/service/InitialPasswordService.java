package com.example.demo.auth.service;

import java.util.UUID;

public interface InitialPasswordService {
    void requestLink(Long owner, UUID sid, String clientIp);

    void set(String password, String token, String clientIp);
}
