package com.teachdemo.product.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class AdminSessionVerifier {
    private static final String CSRF_HEADER = "X-CSRF-TOKEN";
    private final RestClient personal;
    private final URI endpoint;

    AdminSessionVerifier(@Value("${product.admin-session-url}") URI endpoint) {
        this.endpoint = endpoint;
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        factory.setReadTimeout(Duration.ofSeconds(2));
        personal = RestClient.builder().requestFactory(factory).build();
    }

    public Access verify(HttpServletRequest request) {
        String cookie = mallSession(request);
        if (cookie == null) return Access.UNAUTHORIZED;
        boolean writes = CsrfFilter.DEFAULT_CSRF_MATCHER.matches(request);
        try {
            int status = check(writes ? HttpMethod.POST : HttpMethod.GET, cookie, request.getHeader(CSRF_HEADER));
            if (status == 403 && writes) {
                // An expired session may fail CSRF before Spring checks authentication.
                return switch (check(HttpMethod.GET, cookie, null)) {
                    case 204 -> Access.INVALID_CSRF_TOKEN;
                    case 401 -> Access.UNAUTHORIZED;
                    case 403 -> Access.FORBIDDEN;
                    default -> Access.SESSION_CHECK_UNAVAILABLE;
                };
            }
            return switch (status) {
                case 204 -> Access.ALLOWED;
                case 401 -> Access.UNAUTHORIZED;
                case 403 -> Access.FORBIDDEN;
                default -> Access.SESSION_CHECK_UNAVAILABLE;
            };
        } catch (RestClientException ex) {
            return Access.SESSION_CHECK_UNAVAILABLE;
        }
    }

    private int check(HttpMethod method, String cookie, String csrf) {
        var request = personal.method(method).uri(endpoint).header(HttpHeaders.COOKIE, cookie);
        if (csrf != null && HttpMethod.POST.equals(method)) request.header(CSRF_HEADER, csrf);
        return request.exchange((req, res) -> res.getStatusCode().value());
    }

    private static String mallSession(HttpServletRequest request) {
        if (request.getCookies() == null) return null;
        for (Cookie cookie : request.getCookies()) {
            if ("MALL_SESSION".equals(cookie.getName()) && cookie.getValue().matches("[A-Za-z0-9.-]+")) {
                return "MALL_SESSION=" + cookie.getValue();
            }
        }
        return null;
    }

    public enum Access {
        ALLOWED(204, ""),
        UNAUTHORIZED(401, "请先登录"),
        FORBIDDEN(403, "需要管理员权限"),
        INVALID_CSRF_TOKEN(403, "请重新获取 CSRF 令牌"),
        SESSION_CHECK_UNAVAILABLE(503, "暂时无法校验登录状态");

        public final int status;
        public final String message;

        Access(int status, String message) {
            this.status = status;
            this.message = message;
        }
    }
}
