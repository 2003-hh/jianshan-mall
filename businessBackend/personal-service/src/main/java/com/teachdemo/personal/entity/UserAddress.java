package com.teachdemo.personal.entity;

import com.teachdemo.personal.dto.address.AddressInput;

public class UserAddress {

    private Long id;
    private final String userId;
    private final AddressInput input;
    private final boolean primary;

    public UserAddress(String userId, AddressInput input, boolean primary) {
        this.userId = userId;
        this.input = input;
        this.primary = primary;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getUserId() {
        return userId;
    }

    public AddressInput getInput() {
        return input;
    }

    public boolean isPrimary() {
        return primary;
    }
}
