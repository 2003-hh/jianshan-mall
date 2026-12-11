package com.teachdemo.trade.shared;

import java.math.BigDecimal;

public final class Money {
    private Money() {}

    public static String format(BigDecimal amount) {
        return amount.setScale(2).toPlainString();
    }
}
