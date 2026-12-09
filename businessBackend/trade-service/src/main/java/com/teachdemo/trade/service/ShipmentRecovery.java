package com.teachdemo.trade.service;

import com.teachdemo.trade.repository.ShipmentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class ShipmentRecovery {
    private static final Logger LOGGER = LoggerFactory.getLogger(ShipmentRecovery.class);
    private final ShipmentRepository repository;
    private final ShipmentService shipments;

    ShipmentRecovery(ShipmentRepository repository, ShipmentService shipments) {
        this.repository = repository;
        this.shipments = shipments;
    }

    @Scheduled(fixedDelayString = "${trade.fulfillment.scan-delay-ms:5000}")
    public void run() {
        for (var due : repository.due()) {
            safely(due.orderNo(), () -> shipments.autoAdvance(due));
        }
        for (String number : repository.dueReceipts()) {
            safely(number, () -> shipments.autoConfirm(number));
        }
    }

    private static void safely(String number, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException ex) {
            LOGGER.warn("Fulfillment recovery deferred for {} ({})", number, ex.getClass().getSimpleName());
        }
    }
}
