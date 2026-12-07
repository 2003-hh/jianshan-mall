package com.teachdemo.personal.dto.address;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AddressInput(
    @NotBlank @Size(max = 64) String name,
    @NotBlank @Size(max = 32) String phone,
    @NotBlank @Size(max = 128) String region,
    @NotBlank @Size(max = 255) String street,
    Boolean primary
) {
    public AddressInput {
        name = strip(name);
        phone = strip(phone);
        region = strip(region);
        street = strip(street);
    }

    private static String strip(String value) {
        return value == null ? null : value.strip();
    }
}
