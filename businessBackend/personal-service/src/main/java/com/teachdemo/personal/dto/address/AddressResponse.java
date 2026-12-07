package com.teachdemo.personal.dto.address;

public record AddressResponse(long id, String name, String phone, String region, String street, boolean primary) {
}
