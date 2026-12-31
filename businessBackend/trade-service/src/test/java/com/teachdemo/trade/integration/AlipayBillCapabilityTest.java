package com.teachdemo.trade.integration;

import com.alipay.api.DefaultAlipayClient;
import com.alipay.api.request.AlipayDataDataserviceBillDownloadurlQueryRequest;
import com.alipay.api.request.AlipayTradeFastpayRefundQueryRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.FileSystemResource;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.URI;
import java.nio.charset.Charset;
import java.sql.DriverManager;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "alipay.probe", matches = "true")
class AlipayBillCapabilityTest {
    @Test
    void checkSandbox() throws Exception {
        var yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new FileSystemResource("../config/application.yml"));
        var p = yaml.getObject();
        var sandbox = new AlipaySandboxClient(new ObjectMapper(), true,
                p.getProperty("TRADE_ALIPAY_APP_ID"), p.getProperty("TRADE_ALIPAY_SELLER_ID"),
                p.getProperty("TRADE_ALIPAY_PRIVATE_KEY_PATH"), p.getProperty("TRADE_ALIPAY_PUBLIC_KEY"), "");
        var client = (DefaultAlipayClient) ReflectionTestUtils.getField(sandbox, "client");
        // Only read historical successful refunds. Prefer a completed billing day.
        try (var db = DriverManager.getConnection(p.getProperty("MALL_JDBC_URL"),
                p.getProperty("MALL_DB_USER"), p.getProperty("MALL_DB_PASSWORD"));
             var stmt = db.createStatement();
             var rows = stmt.executeQuery("""
                 SELECT r.refund_no, r.amount, p.payment_no, p.channel_trade_no,
                        DATE(r.refunded_at + INTERVAL 8 HOUR) AS bill_day
                 FROM refund_transaction r JOIN payment_transaction p ON p.id=r.payment_id
                 WHERE r.refunded_at IS NOT NULL ORDER BY r.refunded_at LIMIT 1
                 """)) {
            assertTrue(rows.next());
            var day = rows.getString("bill_day");
            var refund = rows.getString("refund_no");
            var payment = rows.getString("payment_no");
            var query = new AlipayTradeFastpayRefundQueryRequest();
            query.setBizContent(new ObjectMapper().writeValueAsString(java.util.Map.of(
                    "trade_no", rows.getString("channel_trade_no"), "out_request_no", refund)));
            var result = client.execute(query);
            boolean match = refund.equals(result.getOutRequestNo()) && payment.equals(result.getOutTradeNo())
                    && rows.getString("channel_trade_no").equals(result.getTradeNo())
                    && result.getRefundAmount() != null
                    && rows.getBigDecimal("amount").compareTo(new java.math.BigDecimal(result.getRefundAmount())) == 0;
            System.out.printf("PROBE refund %s %s status=%s match=%s day=%s%n",
                    result.getCode(), result.getSubCode(), result.getRefundStatus(), match, day);

            for (String date : java.util.Set.copyOf(java.util.List.of(day, "2026-12-08"))) {
                System.out.println("PROBE date="+date);
                var request = new AlipayDataDataserviceBillDownloadurlQueryRequest();
                request.setBizContent("{\"bill_type\":\"trade\",\"bill_date\":\"" + date + "\"}");
                var bill = client.execute(request);
                System.out.printf("PROBE bill %s %s %s%n", bill.getCode(), bill.getSubCode(), bill.getSubMsg());
                assertTrue(bill.isSuccess());
                var url = URI.create(bill.getBillDownloadUrl().replaceFirst("^http:", "https:"));
                assertEquals("https", url.getScheme());
                assertEquals("dwbillcenter-sandbox.dl.alipaydev.com", url.getHost());
                System.out.println("PROBE host=" + url.getHost());
                var connection = (javax.net.ssl.HttpsURLConnection) url.toURL().openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(10000);
                System.out.println("PROBE download=" + connection.getResponseCode() + " " + connection.getContentType());
                assertEquals(200, connection.getResponseCode());
                boolean found = false;
                try (var zip = new ZipInputStream(connection.getInputStream(), Charset.forName("GBK"))) {
                    while (zip.getNextEntry() != null) {
                        var csv = new String(zip.readAllBytes(), Charset.forName("GBK"));
                        System.out.println("PROBE payment=" + csv.contains(payment) + " refund=" + csv.contains(refund));
                        System.out.printf("PROBE rows=%d trade=%s%n",csv.lines().count(),csv.contains(rows.getString("channel_trade_no")));


                        if (csv.contains("支付宝交易号")) {
                            var lines = csv.lines().dropWhile(l -> !l.contains("支付宝交易号")).skip(1)
                                    .takeWhile(l -> !l.startsWith("#")).filter(l -> !l.isBlank()).toList();
                            System.out.println("PROBE detail rows=" + lines.size() + " hash=" + lines.hashCode());
                        }
                        try (var st = db.createStatement(); var rs = st.executeQuery("SELECT payment_no FROM payment_transaction WHERE paid_at IS NOT NULL")) {
                            int n = 0;
                            while (rs.next()) if (csv.contains(rs.getString(1))) n++;
                            System.out.println("PROBE local matches="+n);
                        }
                        found |= csv.lines().anyMatch(line -> line.contains(payment) && line.contains(refund));
                    }
                }
                System.out.println("PROBE matched bill row=" + found);
            }
            assertTrue(match && "REFUND_SUCCESS".equals(result.getRefundStatus()));
        }
    }
}