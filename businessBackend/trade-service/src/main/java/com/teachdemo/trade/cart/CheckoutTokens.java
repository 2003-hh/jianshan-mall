package com.teachdemo.trade.cart;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.teachdemo.trade.cart.TradeData.Preview;
import com.teachdemo.trade.shared.TradeException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class CheckoutTokens {
    private final ObjectMapper json;
    private final byte[] secret;

    CheckoutTokens(ObjectMapper json, @Value("${TRADE_CHECKOUT_SIGNING_KEY:}") String key) {
        this.json = json;
        this.secret = key.getBytes(StandardCharsets.UTF_8);
    }

    Preview issue(String user, Preview quote) {
        if (!quote.canSubmit()) return quote;
        Instant expiry = Instant.ofEpochSecond(Instant.now().getEpochSecond() + 600);
        String payload = expiry.getEpochSecond() + "." + quoteDigest(user, quote);
        return new Preview(quote.mode(), quote.items(), quote.address(), quote.subtotal(), quote.freight(),
            quote.payable(), true, quote.blockers(), payload + "." + signature(payload), expiry);
    }

    public String read(String token) {
        if (token == null || !token.matches("[0-9]{1,12}\\.[a-f0-9]{64}\\.[a-f0-9]{64}")) throw changed();
        String[] parts = token.split("\\.");
        if (!MessageDigest.isEqual(parts[2].getBytes(StandardCharsets.US_ASCII),
            signature(parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII))
            || Long.parseLong(parts[0]) <= Instant.now().getEpochSecond()) throw changed();
        return parts[1];
    }

    public String quoteDigest(String user, Preview quote) {
        var address = quote.address();
        List<QuoteLine> lines = quote.items().stream().map(x ->
            new QuoteLine(x.id(), x.version(), x.productId(), x.quantity(), x.unitPrice())).toList();
        return digest(List.of(user, quote.mode(), lines, quote.payable(),
            new Destination(address.id(), address.name(), address.phone(), address.region(), address.street())));
    }

    public String digest(Object value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(value)));
        } catch (GeneralSecurityException | JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private String signature(String payload) {
        if (secret.length < 32) {
            throw new TradeException(HttpStatus.SERVICE_UNAVAILABLE, "CHECKOUT_UNAVAILABLE", "结算凭据暂不可用");
        }
        try {
            Mac hmac = Mac.getInstance("HmacSHA256");
            hmac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return HexFormat.of().formatHex(hmac.doFinal(payload.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public static TradeException changed() {
        return new TradeException(HttpStatus.CONFLICT, "CHECKOUT_CHANGED", "结算信息已变化，请重新预览并确认");
    }

    private record QuoteLine(Long id, Long version, long productId, int quantity, String price) {}
    private record Destination(long id, String name, String phone, String region, String street) {}
}
