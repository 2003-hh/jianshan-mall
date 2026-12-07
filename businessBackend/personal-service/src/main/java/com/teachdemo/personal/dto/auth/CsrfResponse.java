package com.teachdemo.personal.dto.auth;

public record CsrfResponse(String headerName, String token) {
}
