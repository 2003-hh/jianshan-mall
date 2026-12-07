package com.teachdemo.personal.dto.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record Credentials(
    @NotBlank @Size(max = 30) String username,
    @NotBlank @Size(max = 64) String password
) {
    public Credentials {
        if (username != null) {
            username = username.strip();
        }
    }
}
