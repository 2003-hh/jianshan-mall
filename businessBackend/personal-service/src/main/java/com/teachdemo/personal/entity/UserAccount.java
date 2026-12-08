package com.teachdemo.personal.entity;

public record UserAccount(String userId, String username, String passwordHash, String status, String nickname,
                          String roleCode) {

    public boolean active() {
        return "ACTIVE".equals(status);
    }
}
