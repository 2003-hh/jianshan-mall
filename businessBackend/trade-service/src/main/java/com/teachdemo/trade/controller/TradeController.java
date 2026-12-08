package com.teachdemo.trade.controller;

import static com.teachdemo.trade.dto.ApiResponse.ok;

import com.teachdemo.trade.dto.ApiResponse;
import com.teachdemo.trade.dto.TradeData.*;
import com.teachdemo.trade.service.CartService;
import com.teachdemo.trade.service.CheckoutService;
import com.teachdemo.trade.service.TradeException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@RequestMapping("/api/mall")
class TradeController {
    private static final String ITEMS = "/cart/items";
    private final CartService cart;
    private final CheckoutService checkout;

    TradeController(CartService cart, CheckoutService checkout) {
        this.cart = cart;
        this.checkout = checkout;
    }

    @GetMapping(ITEMS)
    ApiResponse<Page> list(@AuthenticationPrincipal String user, @RequestParam(defaultValue = "1") int page,
                           @RequestParam(defaultValue = "10") int size) {
        return ok(cart.list(user, page, size));
    }

    @GetMapping(ITEMS + "/{productId}")
    ApiResponse<Line> get(@AuthenticationPrincipal String user, @PathVariable long productId) {
        return ok(cart.get(user, productId));
    }

    @PutMapping(ITEMS + "/{productId}")
    ApiResponse<Line> put(@AuthenticationPrincipal String user, @PathVariable long productId, @RequestBody Quantity input) {
        return ok(cart.put(user, productId, input));
    }

    @PatchMapping("/cart/selection")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void select(@AuthenticationPrincipal String user, @RequestBody Selection input) {
        cart.select(user, input);
    }

    @DeleteMapping(ITEMS + "/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal String user, @PathVariable long id, @RequestParam long version) {
        cart.delete(user, id, version);
    }

    @PostMapping("/checkout/preview")
    ApiResponse<Preview> preview(@AuthenticationPrincipal String user, @RequestBody PreviewRequest input,
                                 HttpServletRequest request) {
        return ok(checkout.preview(user, input, request));
    }

    @ExceptionHandler(TradeException.class)
    ResponseEntity<ApiResponse<Void>> tradeError(TradeException ex) {
        return ResponseEntity.status(ex.status()).body(ApiResponse.error(ex.code(), ex.getMessage()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
        MissingServletRequestParameterException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ApiResponse<Void> invalid() { return ApiResponse.error("INVALID_INPUT", "请求参数格式无效"); }
}
