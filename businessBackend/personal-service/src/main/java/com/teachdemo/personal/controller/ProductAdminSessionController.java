package com.teachdemo.personal.controller;

import com.teachdemo.personal.service.AccountService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ProductAdminSessionController {
    private final AccountService accounts;

    ProductAdminSessionController(AccountService accounts) {
        this.accounts = accounts;
    }

    // POST also passes through the normal session-backed CSRF filter.
    @RequestMapping(path = "/internal/product-admin/session", method = {RequestMethod.GET, RequestMethod.POST})
    ResponseEntity<Void> check(@AuthenticationPrincipal String userId) {
        return "ADMIN".equals(accounts.currentUser(userId).roleCode())
            ? ResponseEntity.noContent().build()
            : ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    }
}
