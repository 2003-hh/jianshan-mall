package com.teachdemo.trade.controller;

import com.teachdemo.trade.dto.ApiResponse;
import com.teachdemo.trade.dto.PaymentData.View;
import com.teachdemo.trade.service.PaymentService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/mall/orders/{orderNo}/payments")
class PaymentController {
    private final PaymentService payments;

    PaymentController(PaymentService payments) {
        this.payments = payments;
    }

    @PostMapping
    ResponseEntity<ApiResponse<View>> start(@AuthenticationPrincipal String user, @PathVariable String orderNo) {
        return response(payments.start(user, orderNo));
    }

    @PostMapping("/query")
    ResponseEntity<ApiResponse<View>> query(@AuthenticationPrincipal String user, @PathVariable String orderNo) {
        return response(payments.query(user, orderNo));
    }

    private ResponseEntity<ApiResponse<View>> response(View view) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(view));
    }
}
