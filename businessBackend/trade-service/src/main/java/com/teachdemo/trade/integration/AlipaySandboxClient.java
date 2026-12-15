package com.teachdemo.trade.integration;

import com.alipay.api.AlipayApiException;
import com.alipay.api.AlipayConfig;
import com.alipay.api.domain.AlipayTradeCloseModel;
import com.alipay.api.request.AlipayTradeCloseRequest;
import com.alipay.api.AlipayRequest;
import com.alipay.api.AlipayResponse;
import com.alipay.api.DefaultAlipayClient;
import com.alipay.api.domain.AlipayTradeFastpayRefundQueryModel;
import com.alipay.api.domain.AlipayTradePagePayModel;
import com.alipay.api.domain.AlipayTradeQueryModel;
import com.alipay.api.domain.AlipayTradeRefundModel;
import com.alipay.api.internal.parser.json.ObjectJsonParser;
import com.alipay.api.internal.util.AlipaySignature;
import com.alipay.api.request.AlipayTradeFastpayRefundQueryRequest;
import com.alipay.api.request.AlipayTradePagePayRequest;
import com.alipay.api.request.AlipayTradeQueryRequest;
import com.alipay.api.request.AlipayTradeRefundRequest;
import com.alipay.api.response.AlipayTradeQueryResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.teachdemo.trade.order.OrderRow;
import com.teachdemo.trade.payment.PaymentRow;
import com.teachdemo.trade.refund.RefundTask;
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
    // 指定沙箱网关地址。
    private static final String SANDBOX_URL = "https://openapi-sandbox.dl.alipaydev.com/gateway.do";
    // 签名与验签使用 UTF-8。
    private static final String CHARSET = "UTF-8";
    // 签名算法为 RSA2。
    private static final String SIGN_TYPE = "RSA2";
    // 支付宝业务时间按东八区解释。
    private static final ZoneOffset CHINA = ZoneOffset.ofHours(8);
    // 渠道时间按这个固定格式解析和输出。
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
        // 配置关闭时 SDK 对象保持为空，开启时才读取密钥。
        this.client = enabled ? configure(keyPath) : null;
    }

    private DefaultAlipayClient configure(String keyPath) {
        // 启用时检查必需配置，缺少任一项都会导致初始化失败。
        if (appId.isBlank() || sellerId.isBlank() || keyPath.isBlank() || publicKey.isBlank()) {
            throw new IllegalStateException("Incomplete Alipay sandbox configuration");
        }
        try {
            // 构造 SDK 配置对象。
            var config = new AlipayConfig();
            // 指定请求发送的沙箱网关。
            config.setServerUrl(SANDBOX_URL);
            // 声明是哪个商户应用发起请求。
            config.setAppId(appId);
            // 从应用私钥文件读 PEM 内容，续行去掉头尾和空白后交给 SDK。
            config.setPrivateKey(Files.readString(Path.of(keyPath)).replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "").replaceAll("\\s+", ""));
            // 保存用于验证支付宝响应的公钥。
            config.setAlipayPublicKey(publicKey);
            // 使用 JSON 响应。
            config.setFormat("json");
            // 指定报文字符编码。
            config.setCharset(CHARSET);
            // 指定请求签名算法。
            config.setSignType(SIGN_TYPE);
            // 建连最多等待 2500 毫秒。
            config.setConnectTimeout(2500);
            // 读取响应最多等待 4500 毫秒。
            config.setReadTimeout(4500);
            // 根据配置建立 SDK 客户端对象。
            return new DefaultAlipayClient(config);
        } catch (IOException | AlipayApiException ex) {
            throw new IllegalStateException("Unable to load Alipay sandbox configuration");
        }
    }

    public boolean enabled() {
        // 启用以 SDK 客户端是否存在为准。
        return client != null;
    }

    // 使用应用私钥签发电脑网站支付链接。浏览器回跳地址用于导航，付款结果由后端查单确认。
    public String checkout(OrderRow order, PaymentRow payment) throws AlipayApiException {
        // 构造电脑网站支付请求。
        var request = new AlipayTradePagePayRequest();
        // 收银台结束后浏览器回到商城配置的地址。
        request.setReturnUrl(returnUrl);
        // 准备支付业务字段。
        var model = new AlipayTradePagePayModel();
        // 支付宝用商城支付号识别这笔交易。
        model.setOutTradeNo(payment.paymentNo());
        // 选择电脑网站的即时到账产品。
        model.setProductCode("FAST_INSTANT_TRADE_PAY");
        // 在收银台显示商城名和订单号。
        model.setSubject("见山商城 " + order.orderNo());
        // 转成普通十进制文本，避免科学计数法，金额来自已存支付单。
        model.setTotalAmount(payment.amount().toPlainString());
        // 将数据库 UTC 截止时间换算到东八区并按渠道格式输出。
        model.setTimeExpire(TIME.format(order.expiresAt().atOffset(ZoneOffset.UTC).withOffsetSameInstant(CHINA)));
        // 把业务字段放入请求对象。
        request.setBizModel(model);
        // SDK 在本地签名，生成浏览器可打开的 GET 链接。
        String url = client.pageExecute(request, "GET").getBody();
        // 确认链接指向预期沙箱网关，否则按签发异常处理。
        if (url == null || !url.startsWith(SANDBOX_URL + "?")) throw new AlipayApiException("Invalid checkout URL");
        // 交回业务层，最终作为 checkoutUrl 返回前台。
        return url;
    }

    // 按商城支付号向支付宝查询，先验签响应，再检查单号、金额与响应中提供的归属字段。
    public Result query(PaymentRow payment) throws AlipayApiException, IOException {
        // 构造主动查单请求。
        var request = new AlipayTradeQueryRequest();
        // 准备查单业务参数，只指定原商城支付号。
        var model = new AlipayTradeQueryModel();
        // 支付宝用商城支付号识别这笔交易。
        model.setOutTradeNo(payment.paymentNo());
        // 把业务字段放入请求对象。
        request.setBizModel(model);
        // 向支付宝发出网络请求，取得渠道响应。
        var response = client.execute(request);
        // 使用 SDK 解析器提取渠道签名所覆盖的原始内容。
        var parser = new ObjectJsonParser<>(AlipayTradeQueryResponse.class);
        // 从原响应中提取签名和待验签正文。
        var signed = parser.getSignItem(request, response.getBody());
        // 缺少签名或正文，以及下一行的验签失败，都不能信任结果。
        if (signed == null || signed.getSign() == null || signed.getSignSourceDate() == null
            || !AlipaySignature.verify(signed.getSignSourceDate(), signed.getSign(), publicKey, CHARSET, SIGN_TYPE)) {
            // 返回待确认状态，并保留验签失败原因。
            return Result.defer("CHANNEL_SIGNATURE_UNVERIFIED");
        }
        JsonNode body = json.readTree(signed.getSignSourceDate());
        if (!response.isSuccess()) {
            // 查无交易可触发释放，只采信验签正文中与本次商户支付号一致的明确结果。
            if (!"40004".equals(body.path("code").asText())
                || !"ACQ.TRADE_NOT_EXIST".equals(body.path("sub_code").asText())) {
                return Result.defer("CHANNEL_QUERY_UNAVAILABLE");
            }
            if (!payment.paymentNo().equals(body.path("out_trade_no").asText())
                || differs(body, "app_id", appId) || differs(body, "seller_id", sellerId)
                || body.hasNonNull("trade_no") || body.hasNonNull("send_pay_date")) {
                return Result.defer("CHANNEL_DATA_MISMATCH");
            }
            return new Result(State.MISSING, null, null, null);
        }
        // 取支付宝交易号，成功确认后会写入支付表。
        String tradeNo = response.getTradeNo();
        // 先核对查回的商城支付号一致，并要求渠道交易号可用。
        if (!payment.paymentNo().equals(response.getOutTradeNo()) || tradeNo == null || tradeNo.isBlank()
            // 检查支付宝号长度与金额存在性。
            || tradeNo.length() > 128 || response.getTotalAmount() == null
            // 把渠道金额转成 BigDecimal 后按数值核对。
            || payment.amount().compareTo(new BigDecimal(response.getTotalAmount())) != 0
            // 字段存在时核对应用和商家。
            || differs(body, "app_id", appId) || differs(body, "seller_id", sellerId)
            // 字段存在时核对币种。
            || differs(body, "trans_currency", payment.currency())) {
            // 发现不匹配先保留为待确认。
            return Result.defer("CHANNEL_DATA_MISMATCH");
        }
        // 将支付宝状态转换成业务层可处理的结果。时间统一转换成 UTC 后交给业务层。
        return switch (body.path("trade_status").asText()) {
            // 交易成功或完成都映射为 PAID，并附带流水号和时间。
            case "TRADE_SUCCESS", "TRADE_FINISHED" -> new Result(State.PAID, tradeNo, paidAt(body), null);
            // 支付宝确认仍在等买家付款。
            case "WAIT_BUYER_PAY" -> body.hasNonNull("send_pay_date") || body.hasNonNull("refund_date")
                ? Result.defer("CHANNEL_DATA_MISMATCH") : new Result(State.WAITING, tradeNo, null, null);
            // 支付宝交易已关闭，交由商城业务层决定如何处理。
            case "TRADE_CLOSED" -> new Result(State.CLOSED, tradeNo, null, null);
            // 其他状态保留待确认。
            default -> Result.defer("CHANNEL_STATUS_UNKNOWN");
        };
    }

    // 按原支付宝交易号、商城退款号和整单金额发起原路退款。
    // 仅在同一次查询明确待付后调用。TRADE_CLOSED 本身无法排除付后全退。
    public Result close(PaymentRow payment, String tradeNo) throws AlipayApiException, IOException {
        var request = new AlipayTradeCloseRequest();
        var model = new AlipayTradeCloseModel();
        model.setOutTradeNo(payment.paymentNo());
        request.setBizModel(model);
        JsonNode body = verifiedBody(request);
        if (!"10000".equals(body.path("code").asText())
            || !payment.paymentNo().equals(body.path("out_trade_no").asText())
            || !tradeNo.equals(body.path("trade_no").asText())
            || differs(body, "app_id", appId) || differs(body, "seller_id", sellerId)) {
            return Result.defer("CHANNEL_CLOSE_UNCONFIRMED");
        }
        return new Result(State.UNPAID_CLOSED, tradeNo, null, null);
    }

    public void submitRefund(RefundTask task) throws AlipayApiException, IOException {
        var request = new AlipayTradeRefundRequest();
        var model = new AlipayTradeRefundModel();
        model.setTradeNo(task.channelTradeNo());
        model.setOutRequestNo(task.refundNo());
        model.setRefundAmount(task.amount().toPlainString());
        // 把业务字段放入请求对象。
        request.setBizModel(model);
        verifiedBody(request);
    }

    // 验签后核对交易号、退款号、金额和渠道状态，再确认退款成功。
    public RefundResult queryRefund(RefundTask task) throws AlipayApiException, IOException {
        var request = new AlipayTradeFastpayRefundQueryRequest();
        var model = new AlipayTradeFastpayRefundQueryModel();
        model.setTradeNo(task.channelTradeNo());
        model.setOutRequestNo(task.refundNo());
        // 把业务字段放入请求对象。
        request.setBizModel(model);
        var body = verifiedBody(request);
        if (!"10000".equals(body.path("code").asText())) {
            return RefundResult.unknown("REFUND_QUERY_UNAVAILABLE");
        }
        if (differs(body, "trade_no", task.channelTradeNo()) || differs(body, "out_trade_no", task.paymentNo())
            || differs(body, "out_request_no", task.refundNo()) || differs(body, "app_id", appId)
            || differs(body, "seller_id", sellerId)) {
            return RefundResult.unknown("REFUND_DATA_MISMATCH");
        }
        var status = body.path("refund_status").asText();
        if (status.isBlank()) return new RefundResult(false, true, null, null, "REFUND_NOT_CONFIRMED");
        if (!"REFUND_SUCCESS".equals(status)) return RefundResult.unknown("REFUND_NOT_CONFIRMED");
        if (!task.channelTradeNo().equals(body.path("trade_no").asText())
            || !task.refundNo().equals(body.path("out_request_no").asText())
            || !task.paymentNo().equals(body.path("out_trade_no").asText())
            || !amountMatches(body.path("refund_amount").asText(), task.amount())
            || (body.hasNonNull("total_amount") && !amountMatches(body.path("total_amount").asText(), task.amount()))) {
            return RefundResult.unknown("REFUND_DATA_MISMATCH");
        }
        String date = body.path("gmt_refund_pay").asText();
        LocalDateTime time = date.isBlank() ? null
            : LocalDateTime.parse(date, TIME).atOffset(CHINA).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        return new RefundResult(true, false, task.channelTradeNo(), time, null);
    }

    private <T extends AlipayResponse> JsonNode verifiedBody(AlipayRequest<T> request) throws AlipayApiException, IOException {
        T response = client.execute(request);
        var parser = new ObjectJsonParser<>(request.getResponseClass());
        // 从原响应中提取签名和待验签正文。
        var signed = parser.getSignItem(request, response.getBody());
        // 缺少签名或正文，以及下一行的验签失败，都不能信任结果。
        if (signed == null || signed.getSign() == null || signed.getSignSourceDate() == null
            || !AlipaySignature.verify(signed.getSignSourceDate(), signed.getSign(), publicKey, CHARSET, SIGN_TYPE)) {
            throw new AlipayApiException("Unverified channel response");
        }
        return json.readTree(signed.getSignSourceDate());
    }

    private static boolean amountMatches(String value, BigDecimal expected) {
        return !value.isBlank() && new BigDecimal(value).compareTo(expected) == 0;
    }

    public record RefundResult(boolean succeeded, boolean retrySubmit, String channelRef, LocalDateTime time, String error) {
        public static RefundResult unknown(String error) {
            return new RefundResult(false, false, null, null, error);
        }
    }

    private static boolean differs(JsonNode body, String field, String expected) {
        // 该字段存在且不为空时才要求等于预期。
        return body.hasNonNull(field) && !expected.equals(body.path(field).asText());
    }

    private static LocalDateTime paidAt(JsonNode body) {
        // 读取支付宝报告的付款时间文本。
        String value = body.path("send_pay_date").asText();
        // 没有渠道付款时间时取当前 UTC 时间，有值则由东八区换算到 UTC。
        return value.isBlank() ? LocalDateTime.now(ZoneOffset.UTC)
            : LocalDateTime.parse(value, TIME).atOffset(CHINA).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    // 定义支付适配层交给业务层的五种查询结果。
    public enum State { UNPAID_CLOSED, PAID, WAITING, CLOSED, MISSING, UNKNOWN }

    public record Result(State state, String tradeNo, LocalDateTime paidAt, String error) {
        public static Result defer(String error) {
            // 创建待确认结果，流水号与付款时间暂时为空。
            return new Result(State.UNKNOWN, null, null, error);
        }
    }
}
