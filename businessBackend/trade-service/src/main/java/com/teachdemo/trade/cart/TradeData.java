package com.teachdemo.trade.cart;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class TradeData {
    private TradeData() {}

    public enum Scope { ITEM, ALL }
    public enum Mode { CART, BUY_NOW }

    public record Quantity(Integer quantity, Long id, Long version) {}
    public record Selection(Scope scope, Boolean selected, Long id, Long version) {}
    public record PreviewRequest(Mode mode, Long productId, Integer quantity, Long addressId) {}

    public record ProductFact(long productId, String code, String name, String imageUrl, BigDecimal price,
                              Integer stock, String unavailableReason) {}
    public record Address(long id, String name, String phone, String region, String street, boolean primary) {}
    public record Session(String userId, Address address, String roleCode) {}

    public record Line(Long id, long productId, int quantity, boolean selected, Long version,
                       String name, String imageUrl, Integer stock, String unitPrice, String lineSubtotal,
                       boolean purchasable, String unavailableReason, String productCode) {}
    public record Summary(long totalQuantity, long selectedQuantity, long purchasableSelectedQuantity,
                          String selectedSubtotal) {}
    public record Page(List<Line> items, long total, int page, int size, Summary summary) {}
    public record Preview(Mode mode, List<Line> items, Address address, String subtotal, String freight,
                          String payable, boolean canSubmit, List<String> blockers,
                          String checkoutToken, Instant checkoutTokenExpiresAt) {}
}
