package com.teachdemo.seckill.controller;

import com.teachdemo.seckill.dto.ApiResponse;
import com.teachdemo.seckill.dto.DisplayData.*;
import com.teachdemo.seckill.service.ActivityException;
import com.teachdemo.seckill.service.DisplayService;
import com.teachdemo.seckill.service.PurchaseEligibility;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
class DisplayController {
    private static final String ROOT = "/api/mall/seckill/activities";
    private final DisplayService display;
    private final String token;

    private final PurchaseEligibility eligibility;

    DisplayController(DisplayService display, PurchaseEligibility eligibility,@Value("${SECKILL_INTERNAL_TOKEN:${TRADE_INTERNAL_TOKEN:}}") String token) {
        this.eligibility = eligibility;
        this.display = display;
        this.token = token;
    }

    @GetMapping(ROOT+"/{activityId}/products/{productId}/purchase")
    ApiResponse<PurchaseEligibility.Result> result(@AuthenticationPrincipal String user,
            @PathVariable long activityId,@PathVariable long productId) {
        return ApiResponse.ok(eligibility.query(user,activityId,productId));
    }

    @PostMapping(ROOT+"/{activityId}/products/{productId}/purchase")
    ApiResponse<PurchaseEligibility.Result> purchase(@AuthenticationPrincipal String user, @PathVariable long activityId,
                                         @PathVariable long productId,
            @RequestAttribute(value="defaultAddress",required=false) com.teachdemo.seckill.integration.InternalClient.Address address) {
        return ApiResponse.ok(eligibility.purchase(user,activityId,productId,address));
    }

    @GetMapping(ROOT)
    ApiResponse<Page> list(@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="10") int size) {
        return ApiResponse.ok(display.list(page,size));
    }

    @GetMapping(ROOT+"/{id}")
    ApiResponse<Detail> detail(@PathVariable long id) {
        return ApiResponse.ok(display.detail(id));
    }

    @PostMapping("/internal/seckill/display/products/{id}")
    void refresh(@PathVariable long id,@RequestHeader(value="X-Seckill-Token",defaultValue="") String presented) {
        if (token.isBlank() || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
                presented.getBytes(StandardCharsets.UTF_8)))
            throw new ActivityException(403,"FORBIDDEN","内部请求未授权");
        display.productChanged(id);
    }

    @ExceptionHandler(ActivityException.class)
    ResponseEntity<ApiResponse<Void>> business(ActivityException ex) {
        return ResponseEntity.status(ex.status).body(ApiResponse.error(ex.code,ex.getMessage()));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse<Void>> invalid() {
        return ResponseEntity.badRequest().body(ApiResponse.error("INVALID_INPUT","参数格式无效"));
    }
}
