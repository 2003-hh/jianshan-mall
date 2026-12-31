package com.teachdemo.ecommerce.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.teachdemo.ecommerce.dto.common.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class AgentBridgeController {
    private final RestClient trade, personal, product;
    private final String consoleOrigin;
    @Value("${SUPPORT_DELEGATION_TOKEN:}")
    private String delegationToken;
    private record Grant(String session, String user, String nickname, Instant until) {}
    private final Map<String, Grant> grants = new ConcurrentHashMap<>();

    public AgentBridgeController(@Value("${AGENT_TRADE_URL:http://127.0.0.1:8085}") String trades,
            @Value("${AGENT_PERSONAL_URL:http://127.0.0.1:8083}") String users,
            @Value("${AGENT_PRODUCT_URL:http://127.0.0.1:8084}") String products,
            @Value("${AGENT_CONSOLE_ORIGIN:http://127.0.0.1:5173}") String origin) {
        trade = RestClient.create(trades);
        personal = RestClient.create(users);
        product = RestClient.create(products);
        consoleOrigin = origin;
    }

    private JsonNode read(RestClient client, String session, String uri, Object... args) {
        var request = client.get().uri(uri, args);
        if (session != null) request.cookie("MALL_SESSION", session);
        try {
            JsonNode body = request.retrieve().body(JsonNode.class);
            if (body == null || !body.path("success").asBoolean() || !body.hasNonNull("data"))
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
            return body.get("data");
        } catch (HttpClientErrorException e) {
            throw new ResponseStatusException(e.getStatusCode());
        } catch (RestClientException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        }
    }

    // 浏览器每轮重新换取委托，原始登录凭证只在 Java 服务间流转。
    @PostMapping("/api/agent/delegate")
    public ApiResponse<?> delegate(@CookieValue("MALL_SESSION") String session,
            @RequestHeader("Origin") String origin, @RequestParam(defaultValue = "false") boolean preview, HttpServletResponse response) {
        if (!consoleOrigin.equals(origin) && !("http://127.0.0.1:5173".equals(consoleOrigin) && "http://localhost:5173".equals(origin))) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return issue(session, preview, false, response);
    }

    @PostMapping("/internal/agent/delegations")
    public ResponseEntity<?> internalDelegate(
            @RequestHeader(value = "X-Support-Delegation-Token", defaultValue = "") String token,
            @CookieValue(value = "MALL_SESSION", required = false) String session,
            HttpServletResponse response) {
        if (delegationToken.isBlank() || !MessageDigest.isEqual(
                delegationToken.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(403).body(ApiResponse.error("FORBIDDEN", "服务未授权"));
        }
        if (session == null || !session.matches("[A-Za-z0-9.-]+")) {
            return ResponseEntity.status(401).body(ApiResponse.error("UNAUTHORIZED", "请重新登录"));
        }
        try {
            return ResponseEntity.ok(issue(session, false, true, response));
        } catch (ResponseStatusException ex) {
            int status = ex.getStatusCode().value();
            if (status == 401 || status == 403)
                return ResponseEntity.status(401).body(ApiResponse.error("UNAUTHORIZED", "请重新登录"));
            return ResponseEntity.status(503).body(ApiResponse.error("UNAVAILABLE", "登录服务暂不可用"));
        }
    }

    private ApiResponse<?> issue(String session, boolean preview, boolean internal, HttpServletResponse response) {
        JsonNode me = read(personal, session, "/api/mall/auth/me");
        String user = me.path("userId").asText("");
        if (user.isBlank()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        Instant now = Instant.now();
        grants.values().removeIf(g -> !g.until().isAfter(now));
        String key = UUID.randomUUID().toString();
        String nickname = me.path("nickname").asText(user);
        var numbers = new ArrayList<String>();
        if (preview) {
            read(trade, session, "/api/mall/orders?page=1&size=10").path("items")
                .forEach(row -> numbers.add(row.path("orderNo").asText()));
        }
        grants.put(key, new Grant(session, user, nickname, now.plusSeconds(180)));
        response.setHeader("Cache-Control", "no-store");
        if (internal) return ApiResponse.success(Map.of("grant", key, "userId", user, "expiresIn", 180));
        return ApiResponse.success(Map.of("grant", key, "userId", user, "nickname", nickname, "orders", numbers));
    }

    private Grant resolve(String key) {
        Grant grant = grants.get(key);
        if (grant == null || !grant.until().isAfter(Instant.now()))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return grant;
    }

    @GetMapping("/api/agent/products")
    public ApiResponse<?> products(@RequestParam String keyword) {
        return ApiResponse.success(read(product, null, "/api/mall/products?keyword={keyword}", keyword).get("items"));
    }

    @GetMapping("/api/agent/products/{id}")
    public ApiResponse<?> product(@PathVariable long id) {
        return ApiResponse.success(read(product, null, "/api/mall/products/{id}", id));
    }

    private ObjectNode summary(JsonNode raw, Grant grant) {
        ObjectNode row = raw.deepCopy();
        row.retain("orderNo", "status", "paymentStatus", "items", "payable", "createdAt", "paidAt",
            "shippedAt", "signedAt", "shipmentStage", "trackingNo", "canRequestRefund", "afterSaleDeadlineAt");
        row.put("userId", grant.user());
        row.set("totalAmount", row.get("payable"));
        row.set("fulfillmentStatus", row.get("status"));
        row.set("logisticsStatus", row.get("shipmentStage"));
        row.set("logisticsNo", row.get("trackingNo"));
        row.set("deliveredAt", row.get("signedAt"));
        return row;
    }

    @GetMapping("/api/agent/private/identity")
    public ApiResponse<?> identity(@RequestHeader("X-Agent-Grant") String key) {
        Grant grant = resolve(key);
        JsonNode me = read(personal, grant.session(), "/api/mall/auth/me");
        if (!grant.user().equals(me.path("userId").asText()))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return ApiResponse.success(Map.of("userId", grant.user()));
    }

    @GetMapping("/api/agent/private/context")
    public ApiResponse<?> context(@RequestHeader("X-Agent-Grant") String key) {
        Grant grant = resolve(key);
        JsonNode page = read(trade, grant.session(), "/api/mall/orders?page=1&size=10");
        var orders = new ArrayList<ObjectNode>();
        page.path("items").forEach(item -> orders.add(summary(item, grant)));
        return ApiResponse.success(Map.of("userId", grant.user(), "nickname", grant.nickname(),
            "orders", orders, "truncated", page.path("total").asLong() > orders.size()));
    }

    @GetMapping("/api/agent/private/orders/{number}")
    public ApiResponse<?> order(@RequestHeader("X-Agent-Grant") String key, @PathVariable String number) {
        Grant grant = resolve(key);
        return ApiResponse.success(orderFacts(grant, number));
    }

    @GetMapping("/api/agent/private/orders/{number}/after-sale-facts")
    public ApiResponse<?> applicationFacts(@RequestHeader("X-Agent-Grant") String key,
                                           @PathVariable String number) {
        Grant grant = resolve(key);
        ObjectNode row = orderFacts(grant, number);
        // 仅在办理时检查已有商城申请；交易服务提交时仍会锁单复核。
        salesFor(grant, number).stream()
            .filter(s -> s.hasNonNull("type") && !"REJECTED".equals(s.path("status").asText()))
            .findFirst().ifPresent(s -> row.set("activeAfterSale", s));
        return ApiResponse.success(row);
    }

    private ObjectNode orderFacts(Grant grant, String number) {
        var row = summary(read(trade, grant.session(), "/api/mall/orders/{no}", number), grant);
        JsonNode options = read(trade, grant.session(), "/api/mall/orders/{no}/after-sales/options", number);
        var types = new ArrayList<String>();
        options.path("options").forEach(o -> types.add(o.path("type").asText()));
        row.put("returnable", types.contains("RETURN_REFUND"));
        row.set("afterSaleOptions", options.get("options"));
        row.set("afterSaleDeadlineAt", options.get("deadlineAt"));
        return row;
    }

    @GetMapping("/api/agent/private/orders/{number}/shipment")
    public ApiResponse<?> shipment(@RequestHeader("X-Agent-Grant") String key, @PathVariable String number) {
        ObjectNode info = read(trade, resolve(key).session(), "/api/mall/orders/{no}/shipment", number).deepCopy();
        return ApiResponse.success(info.retain("orderNo", "stage", "carrierCode", "trackingNo", "events", "signedAt"));
    }

    @GetMapping("/api/agent/private/after-sales/{requestId}")
    public ApiResponse<?> sale(@RequestHeader("X-Agent-Grant") String key,
                               @PathVariable String requestId) {
        if (!requestId.matches("[a-zA-Z0-9_-]+")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        ObjectNode sale = read(trade, resolve(key).session(), "/api/mall/after-sales/{id}", requestId).deepCopy();
        if (!requestId.equals(sale.path("requestId").asText())) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return ApiResponse.success(sale.retain("requestId", "orderNo", "requestType", "type", "status", "createdAt", "refundedAt"));
    }

    @GetMapping("/api/agent/private/orders/{number}/after-sales")
    public ApiResponse<?> sales(@RequestHeader("X-Agent-Grant") String key, @PathVariable String number) {
        return ApiResponse.success(salesFor(resolve(key), number));
    }

    private List<ObjectNode> salesFor(Grant grant, String number) {
        var matches = new ArrayList<ObjectNode>();
        long seen = 0;
        for (int page = 1; ; page++) {
            JsonNode data = read(trade, grant.session(), "/api/mall/after-sales?page={page}&size=10", page);
            JsonNode items = data.required("items");
            for (JsonNode item : items) {
                if (number.equals(item.path("orderNo").asText())) {
                    ObjectNode sale = item.deepCopy();
                    matches.add(sale.retain("requestId", "orderNo", "requestType", "type", "status", "createdAt", "refundedAt"));
                }
            }
            seen += items.size();
            if (seen >= data.required("total").asLong()) break;
            if (items.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        }
        return matches;
    }
}
