package com.teachdemo.trade.entity;

import com.teachdemo.trade.dto.ShipmentData.Stage;
import java.time.LocalDateTime;

public record ShipmentRow(long id, String trackingNo, String carrierCode, Stage stage, long version,
                          boolean autoEnabled, LocalDateTime nextStepAt) {
    public record Event(int stepNo, Stage stage, String description, String source, LocalDateTime occurredAt) {}
    public record Due(String orderNo, long version) {}
}
