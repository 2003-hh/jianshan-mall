package com.teachdemo.trade.client;

import com.alipay.api.AlipayApiException;
import com.alipay.api.AlipayConfig;
import com.alipay.api.DefaultAlipayClient;
import com.alipay.api.domain.AlipayTradePagePayModel;
import com.alipay.api.domain.AlipayTradeQueryModel;
import com.alipay.api.internal.parser.json.ObjectJsonParser;
import com.alipay.api.internal.util.AlipaySignature;
import com.alipay.api.request.AlipayTradePagePayRequest;
import com.alipay.api.request.AlipayTradeQueryRequest;
import com.alipay.api.response.AlipayTradeQueryResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.teachdemo.trade.entity.OrderRow;
import com.teachdemo.trade.entity.PaymentRow;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AlipaySandboxClient {
    private static final String SANDBOX_URL = "https://openapi-sandbox.dl.alipaydev.com/gateway.do";
    private static final String CHARSET = "UTF-8";
    private static final String SIGN_TYPE = "RSA2";
    private static final ZoneOffset CHINA = ZoneOffset.ofHours(8);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private final DefaultAlipayClient client;
    private final ObjectMapper json;
    private final String appId;
    private final String sellerId;
    private final String publicKey;
    private final String returnUrl;

    AlipaySandboxClient(ObjectMapper json,
                        @Value("${trade.alipay.enabled:false}") boolean enabled,
                        @Value("${trade.alipay.app-id:}") String appId,
                        @Value("${trade.alipay.seller-id:}") String sellerId,
                        @Value("${trade.alipay.private-key-path:}") String keyPath,
                        @Value("${trade.alipay.public-key:}") String publicKey,
                        @Value("${trade.alipay.return-url:http://127.0.0.1:5174/orders}") String returnUrl) {
        this.json = json;
        this.appId = appId;
        this.sellerId = sellerId;
        this.publicKey = publicKey;
        this.returnUrl = returnUrl;
        this.client = enabled ? configure(keyPath) : null;
    }

    private DefaultAlipayClient configure(String keyPath) {
        if (appId.isBlank() || sellerId.isBlank() || keyPath.isBlank() || publicKey.isBlank()) {
            throw new IllegalStateException("Incomplete Alipay sandbox configuration");
        }
        try {
            var config = new AlipayConfig();
            config.setServerUrl(SANDBOX_URL);
            config.setAppId(appId);
            config.setPrivateKey(Files.readString(Path.of(keyPath)).replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "").replaceAll("\\s+", ""));
            config.setAlipayPublicKey(publicKey);
            config.setFormat("json");
            config.setCharset(CHARSET);
            config.setSignType(SIGN_TYPE);
            config.setConnectTimeout(2500);
            config.setReadTimeout(4500);
            return new DefaultAlipayClient(config);
        } catch (IOException | AlipayApiException ex) {
            throw new IllegalStateException("Unable to load Alipay sandbox configuration");
        }
    }

    public boolean enabled() {
        return client != null;
    }

    public String checkout(OrderRow order, PaymentRow payment) throws AlipayApiException {
        var request = new AlipayTradePagePayRequest();
        request.setReturnUrl(returnUrl);
        var model = new AlipayTradePagePayModel();
        model.setOutTradeNo(payment.paymentNo());
        model.setProductCode("FAST_INSTANT_TRADE_PAY");
        model.setSubject("见山商城 " + order.orderNo());
        model.setTotalAmount(payment.amount().toPlainString());
        model.setTimeExpire(TIME.format(order.expiresAt().atOffset(ZoneOffset.UTC).withOffsetSameInstant(CHINA)));
        request.setBizModel(model);
        String url = client.pageExecute(request, "GET").getBody();
        if (url == null || !url.startsWith(SANDBOX_URL + "?")) throw new AlipayApiException("Invalid checkout URL");
        return url;
    }

    public Result query(PaymentRow payment) throws AlipayApiException, IOException {
        var request = new AlipayTradeQueryRequest();
        var model = new AlipayTradeQueryModel();
        model.setOutTradeNo(payment.paymentNo());
        request.setBizModel(model);
        var response = client.execute(request);
        var parser = new ObjectJsonParser<>(AlipayTradeQueryResponse.class);
        var signed = parser.getSignItem(request, response.getBody());
        if (signed == null || signed.getSign() == null || signed.getSignSourceDate() == null
            || !AlipaySignature.verify(signed.getSignSourceDate(), signed.getSign(), publicKey, CHARSET, SIGN_TYPE)) {
            return Result.defer("CHANNEL_SIGNATURE_UNVERIFIED");
        }
        if (!response.isSuccess()) {
            return "ACQ.TRADE_NOT_EXIST".equals(response.getSubCode())
                ? new Result(State.MISSING, null, null, null) : Result.defer("CHANNEL_QUERY_UNAVAILABLE");
        }

        JsonNode body = json.readTree(signed.getSignSourceDate());
        String tradeNo = response.getTradeNo();
        if (!payment.paymentNo().equals(response.getOutTradeNo()) || tradeNo == null || tradeNo.isBlank()
            || tradeNo.length() > 128 || response.getTotalAmount() == null
            || payment.amount().compareTo(new BigDecimal(response.getTotalAmount())) != 0
            || differs(body, "app_id", appId) || differs(body, "seller_id", sellerId)
            || differs(body, "trans_currency", payment.currency())) {
            return Result.defer("CHANNEL_DATA_MISMATCH");
        }
        return switch (body.path("trade_status").asText()) {
            case "TRADE_SUCCESS", "TRADE_FINISHED" -> new Result(State.PAID, tradeNo, paidAt(body), null);
            case "WAIT_BUYER_PAY" -> new Result(State.WAITING, tradeNo, null, null);
            case "TRADE_CLOSED" -> new Result(State.CLOSED, tradeNo, null, null);
            default -> Result.defer("CHANNEL_STATUS_UNKNOWN");
        };
    }

    private static boolean differs(JsonNode body, String field, String expected) {
        return body.hasNonNull(field) && !expected.equals(body.path(field).asText());
    }

    private static LocalDateTime paidAt(JsonNode body) {
        String value = body.path("send_pay_date").asText();
        return value.isBlank() ? LocalDateTime.now(ZoneOffset.UTC)
            : LocalDateTime.parse(value, TIME).atOffset(CHINA).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    public enum State { PAID, WAITING, CLOSED, MISSING, UNKNOWN }

    public record Result(State state, String tradeNo, LocalDateTime paidAt, String error) {
        public static Result defer(String error) {
            return new Result(State.UNKNOWN, null, null, error);
        }
    }
}
