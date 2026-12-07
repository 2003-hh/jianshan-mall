package com.teachdemo.personal.entity;

public record UserAccount(String userId, String username, String passwordHash, String status, String nickname) {

    public boolean active() {
        return "ACTIVE".equals(status);
    }
}
