package com.teachdemo.trade.shipment;

import java.time.Instant;
import java.util.List;

public final class ShipmentData {
    private ShipmentData() {}

    public enum Stage {
        WAITING_PICKUP("等待揽收"), PICKED_UP("已揽收"), IN_TRANSIT("运输中"),
        OUT_FOR_DELIVERY("派送中"), SIGNED("已签收");

        private final String description;

        Stage(String description) { this.description = description; }
        public String description() { return description; }
        public int stepNo() { return ordinal() + 1; }
        public Stage next() { return values()[ordinal() + 1]; }
    }

    public record Create(String carrierCode) {}
    public record Advance(Long version) {}
    public record Simulation(Boolean autoEnabled, Long version) {}
    public record Event(int stepNo, Stage stage, String description, String source, Instant occurredAt) {}
    public record View(String orderNo, String orderStatus, boolean simulated, String carrierCode, String trackingNo,
                       Stage stage, Long version, Boolean autoEnabled, Instant nextStepAt, Instant signedAt,
                       Instant shippedAt, Instant receiptDueAt, Instant receiptConfirmedAt, String receiptSource,
                       boolean simulationControlsEnabled, List<Event> events) {}
}
