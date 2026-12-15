package com.teachdemo.trade.payment;

import com.teachdemo.trade.payment.PaymentData.View;
import com.teachdemo.trade.shared.ApiResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// 让 Spring 把此类注册成 HTTP 接口，返回值由框架序列化。
@RestController
// 类级路径适用于下面两个方法，{orderNo} 是 URL 中的订单号。
@RequestMapping("/api/mall/orders/{orderNo}/payments")
class PaymentController {
    // 保存支付业务对象，Controller 本身只负责接收请求和返回响应。
    private final PaymentService payments;

    PaymentController(PaymentService payments) {
        // 构造器接收 Spring 注入的业务对象。
        this.payments = payments;
    }

    // 从登录身份取得用户编号。订单归属由 PaymentStore 校验。
    @PostMapping
    // user 来自 Spring Security 的当前身份，orderNo 从路径中取出。
    ResponseEntity<ApiResponse<View>> start(@AuthenticationPrincipal String user, @PathVariable String orderNo) {
        // 先运行发起支付业务，再统一包装 HTTP 响应。
        return response(payments.start(user, orderNo));
    }

    // 主动查询可能更新订单和支付记录，因此使用 POST。
    @PostMapping("/query")
    // 与 start 共享身份和订单号来源，这里只触发查单。
    ResponseEntity<ApiResponse<View>> query(@AuthenticationPrincipal String user, @PathVariable String orderNo) {
        // 把查单后的最新业务视图交给浏览器。
        return response(payments.query(user, orderNo));
    }

    private ResponseEntity<ApiResponse<View>> response(View view) {
        // 返回 HTTP 200，加 no-store 防止缓存带状态或链接的响应。
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(view));
    }
}
