package com.teachdemo.trade.integration;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.core.spi.FilterReply;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class AlipayQueryLogFilterTest {
    @Test
    void suppressesOnlyMissingTradeQueries() {
        var log = new LoggerContext();
        var filter = new AlipayQueryLogFilter();
        var sdk = log.getLogger("sdk.biz.err");
        String missing = "ErrorScene^_^40004^_^ACQ.TRADE_NOT_EXIST^_^null^_^method=alipay.trade.query&sign=x";
        assertEquals(FilterReply.DENY, filter.decide(null, sdk, Level.ERROR, missing, null, null));
        for (String other : new String[]{missing.replace("query", "close"), missing.replace("query", "refund"),
                missing.replace("TRADE_NOT_EXIST", "SYSTEM_ERROR")}) {
            assertEquals(FilterReply.NEUTRAL, filter.decide(null, sdk, Level.ERROR, other, null, null));
        }
        assertEquals(FilterReply.NEUTRAL, filter.decide(null, log.getLogger("sdk.comm.err"), Level.ERROR, missing, null, null));
    }
}
