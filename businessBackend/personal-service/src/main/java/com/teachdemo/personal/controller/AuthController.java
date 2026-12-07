package com.teachdemo.personal.controller;

import com.teachdemo.personal.config.ConsumerSession;
import com.teachdemo.personal.dto.auth.Credentials;
import com.teachdemo.personal.dto.auth.CsrfResponse;
import com.teachdemo.personal.dto.auth.UserSummary;
import com.teachdemo.personal.dto.common.ApiResponse;
import com.teachdemo.personal.service.AccountService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/mall/auth")
public class AuthController {

    private final AccountService accounts;
    private final ConsumerSession sessions;

    public AuthController(AccountService accounts, ConsumerSession sessions) {
        this.accounts = accounts;
        this.sessions = sessions;
    }

    @GetMapping("/csrf")
    public ApiResponse<CsrfResponse> csrf(CsrfToken token) {
        return ApiResponse.success(new CsrfResponse(token.getHeaderName(), token.getToken()));
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<UserSummary> register(@Valid @RequestBody Credentials credentials) {
        return ApiResponse.success(accounts.register(credentials));
    }

    @PostMapping("/login")
    public ApiResponse<UserSummary> login(@Valid @RequestBody Credentials credentials,
                                          HttpServletRequest request, HttpServletResponse response) {
        UserSummary user = accounts.login(credentials);
        sessions.login(user.userId(), request, response);
        return ApiResponse.success(user);
    }

    @GetMapping("/me")
    public ApiResponse<UserSummary> me(@AuthenticationPrincipal String userId) {
        return ApiResponse.success(accounts.currentUser(userId));
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        sessions.logout(request, response);
        return ApiResponse.success(null);
    }
}
