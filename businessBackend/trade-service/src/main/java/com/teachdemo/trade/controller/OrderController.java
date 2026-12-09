package com.teachdemo.trade.controller;

import static com.teachdemo.trade.dto.ApiResponse.ok;

import com.teachdemo.trade.dto.ApiResponse;
import com.teachdemo.trade.dto.OrderData.*;
import com.teachdemo.trade.entity.OrderRow;
import com.teachdemo.trade.service.OrderService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
class OrderController {
    private static final String MALL = "/api/mall/orders";
    private static final String ADMIN = "/api/admin/orders";
    private final OrderService orders;

    OrderController(OrderService orders) {
        this.orders = orders;
    }

    @PostMapping(MALL)
    ResponseEntity<ApiResponse<View>> submit(@AuthenticationPrincipal String user,
        @RequestHeader(value = "Idempotency-Key", required = false) String key,
        @RequestBody Submit input, HttpServletRequest request) {
        Submission result = orders.submit(user, key, input, request);
        var status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return respond(result.order(), status);
    }

    @GetMapping(MALL)
    ApiResponse<Page> list(@AuthenticationPrincipal String user, @RequestParam(required = false) String status,
        @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "10") int size) {
        return ok(orders.list(user, null, status, page, size));
    }

    @GetMapping(MALL + "/{orderNo}")
    ApiResponse<View> detail(@AuthenticationPrincipal String user, @PathVariable String orderNo) {
        return ok(orders.detail(user, orderNo));
    }

    @PostMapping(MALL + "/{orderNo}/cancel")
    ResponseEntity<ApiResponse<View>> cancel(@AuthenticationPrincipal String user, @PathVariable String orderNo) {
        return respond(orders.cancel(user, orderNo), HttpStatus.OK);
    }

    @GetMapping(ADMIN)
    ApiResponse<Page> adminList(@RequestParam(required = false) String orderNo, @RequestParam(required = false) String status,
        @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "10") int size) {
        return ok(orders.list(null, orderNo, status, page, size));
    }

    @GetMapping(ADMIN + "/{orderNo}")
    ApiResponse<View> adminDetail(@PathVariable String orderNo) {
        return ok(orders.adminDetail(orderNo));
    }

    private ResponseEntity<ApiResponse<View>> respond(OrderRow row, HttpStatus success) {
        HttpStatus status = "CREATING".equals(row.status()) || "CLOSING".equals(row.status())
            ? HttpStatus.ACCEPTED : success;
        return ResponseEntity.status(status).body(ok(orders.describe(row, true, false)));
    }
}
