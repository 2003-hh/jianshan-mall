package com.teachdemo.seckill.dto;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

public final class TransferData {
    public record Line(long productId, int quantity, BigDecimal price) {}
    public record Batch(String direction, String originalNo, List<Line> lines) {
        // 双方按商品编号升序、金额两位小数生成同一摘要，查单时也要核对。
        public String digest() {
            var key = new StringBuilder(direction).append('|').append(originalNo);
            for (var line : lines) key.append('|').append(line.productId()).append(':')
                .append(line.quantity()).append(':').append(line.price().setScale(2).toPlainString());
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(key.toString().getBytes(StandardCharsets.UTF_8)));
            } catch (NoSuchAlgorithmException ex) {
                throw new IllegalStateException(ex);
            }
        }
    }
    public record Result(String businessNo, String digest, String status, String failureReason) {}
}
