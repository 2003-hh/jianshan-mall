package com.teachdemo.personal.controller;

import com.teachdemo.personal.dto.address.AddressResponse;
import com.teachdemo.personal.service.AccountService;
import com.teachdemo.personal.service.AddressService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class TradeSessionController {
    private final AccountService accounts;
    private final AddressService addresses;
    private final String token;

    TradeSessionController(AccountService accounts, AddressService addresses,
                           @Value("${TRADE_INTERNAL_TOKEN:}") String token) {
        this.accounts = accounts;
        this.addresses = addresses;
        this.token = token;
    }

    @RequestMapping(path = "/internal/trade/session", method = {RequestMethod.GET, RequestMethod.POST})
    Session check(@AuthenticationPrincipal String userId,
                  @RequestHeader(value = "X-Trade-Internal-Token", defaultValue = "") String presented,
                  @RequestParam(defaultValue = "false") boolean includeAddress,
                  @RequestParam(required = false) Long addressId) {
        if (token.isBlank() || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
            presented.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        var account = accounts.currentUser(userId);
        AddressResponse address = null;
        if (includeAddress) {
            address = addressId == null
                ? addresses.list(userId).stream().filter(AddressResponse::primary).findFirst().orElse(null)
                : addresses.get(userId, addressId);
        }
        return new Session(userId, address, account.roleCode());
    }

    record Session(String userId, AddressResponse address, String roleCode) {}
}
