package com.teachdemo.seckill.controller;

import com.teachdemo.seckill.dto.ApiResponse;
import com.teachdemo.seckill.service.ActivityException;
import com.teachdemo.seckill.service.ReminderService;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@RequestMapping("/api/mall/seckill")
class ReminderController {
    private final ReminderService service;
    ReminderController(ReminderService service) { this.service=service; }

    @RequestMapping(path="/activities/{activityId}/products/{productId}/subscription",
                    method={RequestMethod.PUT,RequestMethod.DELETE})
    ApiResponse<?> change(@AuthenticationPrincipal String user,@PathVariable long activityId,
                          @PathVariable long productId,jakarta.servlet.http.HttpServletRequest request) {
        boolean subscribe="PUT".equals(request.getMethod());
        service.change(user,activityId,productId,subscribe);
        return ApiResponse.ok(Map.of("subscribed",subscribe));
    }

    @GetMapping("/subscriptions")
    ApiResponse<?> subscriptions(@AuthenticationPrincipal String user,@RequestParam(defaultValue="1") int page,
                                 @RequestParam(defaultValue="10") int size) {
        return ApiResponse.ok(service.page(user,page,size,false));
    }

    @GetMapping("/notifications")
    ApiResponse<?> notifications(@AuthenticationPrincipal String user,@RequestParam(defaultValue="1") int page,
                                 @RequestParam(defaultValue="10") int size) {
        return ApiResponse.ok(service.page(user,page,size,true));
    }

    @GetMapping("/notifications/unread-count")
    ApiResponse<?> unread(@AuthenticationPrincipal String user) {
        return ApiResponse.ok(Map.of("count",service.unread(user)));
    }

    @PutMapping("/notifications/{id}/read")
    ApiResponse<?> read(@AuthenticationPrincipal String user,@PathVariable long id) {
        service.read(user,id);
        return ApiResponse.ok(Map.of("read",true));
    }

    @ExceptionHandler(ActivityException.class)
    ResponseEntity<?> error(ActivityException ex) {
        return ResponseEntity.status(ex.status).body(ApiResponse.error(ex.code,ex.getMessage()));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<?> invalid() {
        return ResponseEntity.badRequest().body(ApiResponse.error("INVALID_INPUT","参数格式无效"));
    }
}
