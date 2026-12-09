package com.teachdemo.trade.controller;

import static com.teachdemo.trade.dto.ApiResponse.ok;

import com.teachdemo.trade.dto.ApiResponse;
import com.teachdemo.trade.dto.TradeData.*;
import com.teachdemo.trade.service.CartService;
import com.teachdemo.trade.service.CheckoutService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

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

}
