package com.teachdemo.trade.integration;

import com.teachdemo.trade.cart.TradeData.Address;
import com.teachdemo.trade.cart.TradeData.ProductFact;
import com.teachdemo.trade.cart.TradeData.Session;
import com.teachdemo.trade.order.OrderData.StockLine;
import com.teachdemo.trade.order.OrderData.StockResult;
import com.teachdemo.trade.shared.TradeException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

@Component
public class UpstreamClient {
    private static final String TOKEN_HEADER = "X-Trade-Internal-Token";
    private static final String CSRF_HEADER = "X-CSRF-TOKEN";
    private static final int BATCH_SIZE = 200;
    private final RestClient http;
    private final URI sessionUrl;
    private final URI factsUrl;
    private final String token;

    UpstreamClient(@Value("${trade.personal-session-url}") URI sessionUrl,
                   @Value("${trade.product-facts-url}") URI factsUrl,
                   @Value("${TRADE_INTERNAL_TOKEN:}") String token) {
        this.sessionUrl = sessionUrl;
        this.factsUrl = factsUrl;
        this.token = token;
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        factory.setReadTimeout(Duration.ofSeconds(2));
        http = RestClient.builder().requestFactory(factory).build();
    }

    public Session authenticate(HttpServletRequest request, boolean write) {
        return session(cookie(request), write, request.getHeader(CSRF_HEADER), false, null);
    }

    public StockResult stock(String orderNo, List<StockLine> lines, boolean release) {
        URI url = factsUrl.resolve("stock/" + orderNo + (release ? "/release" : "/reserve"));
        try {
            return http.post().uri(url).header(TOKEN_HEADER, internalToken()).body(lines).exchange((req, response) -> {
                if (response.getStatusCode().value() != 200) throw unavailable();
                StockResult result = response.bodyTo(StockResult.class);
                if (result == null || result.status() == null) throw unavailable();
                return result;
            });
        } catch (RestClientException ex) {
            throw upstreamFailure(ex);
        }
    }

    public Address address(HttpServletRequest request, String user, Long id) {
        Session result = session(cookie(request), false, null, true, id);
        if (!result.userId().equals(user)) throw unauthorized();
        return result.address();
    }

    private Session session(String cookie, boolean write, String csrf, boolean includeAddress, Long id) {
        var url = UriComponentsBuilder.fromUri(sessionUrl);
        if (includeAddress) url.queryParam("includeAddress", true);
        if (id != null) url.queryParam("addressId", id);
        try {
            var request = http.method(write ? HttpMethod.POST : HttpMethod.GET).uri(url.build().toUri())
                .header(HttpHeaders.COOKIE, cookie).header(TOKEN_HEADER, internalToken());
            if (write && csrf != null) request.header(CSRF_HEADER, csrf);
            return request.exchange((req, response) -> {
                int status = response.getStatusCode().value();
                if (status == 200) {
                    Session result = response.bodyTo(Session.class);
                    if (result == null || result.userId() == null) throw unavailable();
                    return result;
                }
                if (status == 401) throw unauthorized();
                if (status == 403 && write) {
                    // Personal-service checks CSRF before determining whether the session has expired.
                    session(cookie, false, null, false, null);
                    throw new TradeException(HttpStatus.FORBIDDEN, "INVALID_CSRF_TOKEN", "请重新获取 CSRF 令牌");
                }
                if (status == 403) throw new TradeException(HttpStatus.FORBIDDEN, "FORBIDDEN", "需要消费者会话");
                if (status == 404 && includeAddress && id != null) {
                    throw new TradeException(HttpStatus.NOT_FOUND, "ADDRESS_NOT_FOUND", "收货地址不存在");
                }
                throw unavailable();
            });
        } catch (RestClientException ex) {
            throw upstreamFailure(ex);
        }
    }

    public Map<Long, ProductFact> products(Collection<Long> ids) {
        var keys = new ArrayList<>(ids.stream().distinct().toList());
        var result = new HashMap<Long, ProductFact>();
        try {
            for (int start = 0; start < keys.size(); start += BATCH_SIZE) {
                List<Long> batch = keys.subList(start, Math.min(start + BATCH_SIZE, keys.size()));
                var facts = http.post().uri(factsUrl).header(TOKEN_HEADER, internalToken()).body(batch)
                    .exchange((req, response) -> {
                        if (response.getStatusCode().value() != 200) throw unavailable();
                        return response.bodyTo(new ParameterizedTypeReference<List<ProductFact>>() {});
                    });
                if (facts == null || facts.size() != batch.size()) throw unavailable();
                for (ProductFact fact : facts) {
                    if (fact == null || !batch.contains(fact.productId()) || result.put(fact.productId(), fact) != null) {
                        throw unavailable();
                    }
                }
            }
            return result;
        } catch (RestClientException ex) {
            throw upstreamFailure(ex);
        }
    }

    private String internalToken() {
        if (token.isBlank()) throw unavailable();
        return token;
    }

    private static String cookie(HttpServletRequest request) {
        if (request.getCookies() != null) {
            for (Cookie cookie : request.getCookies()) {
                if ("MALL_SESSION".equals(cookie.getName()) && cookie.getValue().matches("[A-Za-z0-9.-]+")) {
                    return "MALL_SESSION=" + cookie.getValue();
                }
            }
        }
        throw unauthorized();
    }

    private static TradeException unauthorized() {
        return new TradeException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "请先登录");
    }

    private static TradeException unavailable() {
        return new TradeException(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE", "依赖服务暂不可用，请重试");
    }

    private static TradeException upstreamFailure(RestClientException exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException
                || cause instanceof java.util.concurrent.TimeoutException) {
                return new TradeException(HttpStatus.GATEWAY_TIMEOUT, "DEPENDENCY_TIMEOUT", "依赖服务响应超时，请重试");
            }
        }
        return unavailable();
    }
}
