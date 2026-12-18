package com.teachdemo.seckill.integration;

import com.teachdemo.seckill.dto.TransferData.*;
import com.teachdemo.seckill.service.ActivityException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Locale;
import java.util.List;
import com.teachdemo.seckill.dto.DisplayData.Fact;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class InternalClient {
    public record Address(long id,String name,String phone,String region,String street,boolean primary) {}
    public record Session(String userId, String roleCode, Address address) {}
    private final RestClient http;
    private final String sessionUrl, stockUrl, sessionToken, stockToken;
    @Value("${seckill.product-url}")
    private String productUrl;

    public Fact[] facts(List<Long> ids) {
        try {
            var result = http.post().uri(productUrl).header("X-Trade-Internal-Token",sessionToken)
                .body(ids).retrieve().body(Fact[].class);
            if (result != null && result.length == ids.size()) return result;
        } catch (RestClientException ex) {
            throw new ActivityException(503,"DISPLAY_UNAVAILABLE","商品资料暂不可用");
        }
        throw new ActivityException(503,"DISPLAY_UNAVAILABLE","商品资料不完整");
    }

    InternalClient(@Value("${seckill.session-url}") String sessionUrl, @Value("${seckill.stock-url}") String stockUrl,
                   @Value("${TRADE_INTERNAL_TOKEN:}") String sessionToken,
                   @Value("${SECKILL_INTERNAL_TOKEN:${TRADE_INTERNAL_TOKEN:}}") String stockToken) {
        this.sessionUrl = sessionUrl;
        this.stockUrl = stockUrl;
        this.sessionToken = sessionToken;
        this.stockToken = stockToken;
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        factory.setReadTimeout(Duration.ofSeconds(3));
        http = RestClient.builder().requestFactory(factory).build();
    }

    public Session authenticate(HttpServletRequest request, boolean write) {
        if (request.getCookies() != null) {
            for (var cookie : request.getCookies()) {
                if ("MALL_SESSION".equals(cookie.getName()) && cookie.getValue().matches("[A-Za-z0-9.-]+"))
                    return session(cookie.getValue(),write,request.getHeader("X-CSRF-TOKEN"));
            }
        }
        throw new ActivityException(401,"UNAUTHORIZED","请先登录");
    }

    public boolean connectedBuyer(String cookie,String user) {
        var buyer=session(cookie,false,null);
        return user.equals(buyer.userId()) && "CUSTOMER".equals(buyer.roleCode());
    }

    private Session session(String cookie, boolean write, String csrf) {
        try {
            var req = http.method(write ? HttpMethod.POST : HttpMethod.GET).uri(write ? sessionUrl+"?includeAddress=true" : sessionUrl)
                .header("Cookie","MALL_SESSION=" + cookie).header("X-Trade-Internal-Token",sessionToken);
            if (write && csrf != null) req.header("X-CSRF-TOKEN",csrf);
            return req.exchange((request,response) -> {
                int status = response.getStatusCode().value();
                if (status == 401) throw new ActivityException(401,"UNAUTHORIZED","请先登录");
                if (status == 403 && write) {
                    session(cookie,false,null);
                    throw new ActivityException(403,"INVALID_CSRF_TOKEN","请重新获取 CSRF 令牌");
                }
                if (status == 403) throw new ActivityException(403,"FORBIDDEN","需要管理员权限");
                var user = status == 200 ? response.bodyTo(Session.class) : null;
                if (user == null || user.userId() == null) throw unavailable();
                return user;
            });
        } catch (RestClientException ex) {
            throw unavailable();
        }
    }

    private ActivityException unavailable() {
        return new ActivityException(503,"SESSION_CHECK_UNAVAILABLE","暂时无法校验登录状态");
    }

    public Result transfer(String no, Batch batch, boolean retry) {
        String url = stockUrl + "/" + no;
        Result result = null;
        if (retry) {
            result = http.get().uri(url).header("X-Seckill-Token",stockToken).retrieve().body(Result.class);
            if (result == null || !no.equals(result.businessNo())) throw new IllegalStateException("Unknown stock result");
        }
        if (!retry || "NOT_FOUND".equals(result.status())) {
            result = http.post().uri(url + "/" + batch.direction().toLowerCase(Locale.ROOT))
                .header("X-Seckill-Token",stockToken).body(batch).retrieve().body(Result.class);
        }
        if (result == null || !no.equals(result.businessNo()) || !batch.digest().equals(result.digest())
            || !("SUCCESS".equals(result.status()) || "REJECTED".equals(result.status())))
            throw new IllegalStateException("Unconfirmed stock result");
        return result;
    }
}
