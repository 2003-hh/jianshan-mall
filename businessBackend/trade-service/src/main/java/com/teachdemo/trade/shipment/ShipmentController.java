package com.teachdemo.trade.shipment;

import com.teachdemo.trade.order.OrderData;
import com.teachdemo.trade.shared.ApiResponse;
import com.teachdemo.trade.shipment.ShipmentData.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static com.teachdemo.trade.shared.ApiResponse.ok;

@RestController
class ShipmentController {
    private static final String MALL = "/api/mall/orders/{orderNo}";
    private static final String ADMIN = "/api/admin/orders/{orderNo}/shipment";
    private final ShipmentService shipments;

    ShipmentController(ShipmentService shipments) {
        this.shipments = shipments;
    }

    @GetMapping(MALL + "/shipment")
    ApiResponse<View> buyerDetail(@AuthenticationPrincipal String user, @PathVariable String orderNo) {
        return ok(shipments.detail(user, orderNo));
    }

    @PostMapping(MALL + "/confirm-receipt")
    ApiResponse<OrderData.View> confirm(@AuthenticationPrincipal String user, @PathVariable String orderNo) {
        return ok(shipments.confirm(user, orderNo));
    }

    @GetMapping(ADMIN)
    ApiResponse<View> adminDetail(@PathVariable String orderNo) {
        return ok(shipments.detail(null, orderNo));
    }

    @PostMapping(ADMIN)
    ApiResponse<View> create(@PathVariable String orderNo, @RequestBody Create input) {
        return ok(shipments.create(orderNo, input.carrierCode()));
    }

    @PostMapping(ADMIN + "/advance")
    ApiResponse<View> advance(@PathVariable String orderNo, @RequestBody Advance input) {
        return ok(shipments.advance(orderNo, input.version()));
    }

    @PatchMapping(ADMIN + "/simulation")
    ApiResponse<View> simulation(@PathVariable String orderNo, @RequestBody Simulation input) {
        return ok(shipments.simulation(orderNo, input.autoEnabled(), input.version()));
    }
}
