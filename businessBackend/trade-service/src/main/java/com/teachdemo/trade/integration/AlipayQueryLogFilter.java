package com.teachdemo.trade.integration;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.LoggerFactory;
import org.slf4j.Marker;
import org.springframework.stereotype.Component;

// 未扫码时 SDK 会把查无交易记为 ERROR。只过滤这条查询日志，保留关单、退款和通信异常。
@Component
final class AlipayQueryLogFilter extends TurboFilter {
    @PostConstruct
    void register() {
        if (LoggerFactory.getILoggerFactory() instanceof LoggerContext context) {
            setContext(context);
            start();
            context.addTurboFilter(this);
        }
    }

    @PreDestroy
    void unregister() {
        if (getContext() instanceof LoggerContext context) context.getTurboFilterList().remove(this);
        stop();
    }

    @Override
    public FilterReply decide(Marker marker, Logger logger, Level level, String format, Object[] args, Throwable error) {
        if (level == Level.ERROR && error == null && "sdk.biz.err".equals(logger.getName())
            && format != null && format.startsWith("ErrorScene^_^40004^_^ACQ.TRADE_NOT_EXIST^_^")
            && format.contains("method=alipay.trade.query&")) return FilterReply.DENY;
        return FilterReply.NEUTRAL;
    }
}
