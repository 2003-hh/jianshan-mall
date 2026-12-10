package com.teachdemo.trade.controller;

import static com.teachdemo.trade.dto.ApiResponse.ok;

import com.teachdemo.trade.dto.ApiResponse;
import com.teachdemo.trade.dto.RefundData.*;
import com.teachdemo.trade.service.RefundService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
class RefundController {
    private static final String MALL = "/api/mall/after-sales";
    private static final String ADMIN = "/api/admin/after-sales";
    private final RefundService refunds;

    RefundController(RefundService refunds) { this.refunds = refunds; }

    @GetMapping("/api/mall/orders/{orderNo}/after-sales/options")
    ApiResponse<Options> options(@AuthenticationPrincipal String user, @PathVariable String orderNo) {
        return ok(refunds.options(user, orderNo));
    }

    @PostMapping("/api/mall/orders/{orderNo}/after-sales")
    ApiResponse<View> apply(@AuthenticationPrincipal String user, @PathVariable String orderNo,
                            @RequestHeader(value = "Idempotency-Key", required = false) String key, @RequestBody Apply input) {
        return ok(refunds.apply(user, orderNo, key, input));
    }

    @GetMapping(MALL)
    ApiResponse<Page> list(@AuthenticationPrincipal String user, @RequestParam(required = false) String status,
                           @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "10") int size) {
        return ok(refunds.list(user, status, page, size));
    }

    @GetMapping(MALL + "/{requestId}")
    ApiResponse<View> detail(@AuthenticationPrincipal String user, @PathVariable String requestId) {
        return ok(refunds.detail(user, requestId));
    }

    @GetMapping(ADMIN)
    ApiResponse<Page> auditList(@RequestParam(required = false) String status, @RequestParam(defaultValue = "1") int page,
                                @RequestParam(defaultValue = "10") int size) {
        return ok(refunds.list(null, status, page, size));
    }

    @GetMapping(ADMIN + "/{requestId}")
    ApiResponse<View> auditDetail(@PathVariable String requestId) { return ok(refunds.detail(null, requestId)); }

    @PostMapping(MALL + "/{requestId}/supplement")
    ApiResponse<View> supplement(@AuthenticationPrincipal String user, @PathVariable String requestId,
                                 @RequestBody Supplement input) {
        return ok(refunds.supplement(user, requestId, input));
    }

    @PostMapping(MALL + "/{requestId}/return-shipment")
    ApiResponse<View> returnShipment(@AuthenticationPrincipal String user, @PathVariable String requestId,
                                     @RequestBody ReturnShipment input) {
        return ok(refunds.returnShipment(user, requestId, input));
    }

    @PostMapping(ADMIN + "/{requestId}/confirm-return")
    ApiResponse<View> confirmReturn(@AuthenticationPrincipal String user, @PathVariable String requestId,
                                    @RequestBody ConfirmReturn input) {
        return ok(refunds.confirmReturn(user, requestId, input));
    }

    @PostMapping(ADMIN + "/{requestId}/review")
    ApiResponse<View> review(@AuthenticationPrincipal String user, @PathVariable String requestId, @RequestBody Review input) {
        return ok(refunds.review(user, requestId, input));
    }

    @PostMapping(ADMIN + "/{requestId}/recheck")
    ApiResponse<View> recheck(@PathVariable String requestId) { return ok(refunds.recheck(requestId)); }
}
