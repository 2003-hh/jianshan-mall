package com.teachdemo.product;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teachdemo.product.ProductData.ApiResponse;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Configuration
class ProductSecurity {
    @Bean
    SecurityFilterChain security(HttpSecurity http, ObjectMapper json,
                                 @Value("${product.consumer-session-url}") URI consumerSessionUrl) throws Exception {
        var requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(1200);
        requestFactory.setReadTimeout(1500);
        var consumer = RestClient.builder().requestFactory(requestFactory).build();
        http.formLogin(form -> form.disable())
            .httpBasic(basic -> basic.disable())
            .logout(logout -> logout.disable())
            .requestCache(cache -> cache.disable())
            .csrf(csrf -> csrf.requireCsrfProtectionMatcher(request -> {
                var auth = SecurityContextHolder.getContext().getAuthentication();
                return CsrfFilter.DEFAULT_CSRF_MATCHER.matches(request) && auth != null
                    && auth.getAuthorities().stream().anyMatch(role -> "ROLE_ADMIN".equals(role.getAuthority()));
            }))
            .exceptionHandling(errors -> errors
                .authenticationEntryPoint((request, response, exception) -> {
                    if (knownConsumer(consumer, consumerSessionUrl, request)) {
                        write(json, response, 403, "FORBIDDEN", "需要管理员权限");
                    } else {
                        write(json, response, 401, "UNAUTHORIZED", "需要管理员身份");
                    }
                })
                .accessDeniedHandler((request, response, exception) ->
                    write(json, response, 403, "FORBIDDEN", "无权操作或 CSRF 校验失败")))
            .authorizeHttpRequests(auth -> auth
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers(HttpMethod.GET, "/api/mall/products", "/api/mall/products/**",
                    "/api/mall/product-categories", "/actuator/health").permitAll()
                .requestMatchers("/api/admin/products", "/api/admin/products/**").hasRole("ADMIN")
                .anyRequest().denyAll());
        return http.build();
    }

    // Consumer sessions classify the denial only. They never grant admin authorities.
    private static boolean knownConsumer(RestClient client, URI endpoint, HttpServletRequest request) {
        if (request.getCookies() == null) return false;
        for (Cookie cookie : request.getCookies()) {
            if (!"MALL_SESSION".equals(cookie.getName()) || !cookie.getValue().matches("[A-Za-z0-9.-]+")) continue;
            try {
                return client.get().uri(endpoint).header(HttpHeaders.COOKIE, "MALL_SESSION=" + cookie.getValue())
                    .exchange((req, res) -> res.getStatusCode().value() == 200);
            } catch (RestClientException ex) {
                return false;
            }
        }
        return false;
    }

    private static void write(ObjectMapper json, HttpServletResponse response, int status,
                              String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        json.writeValue(response.getWriter(), ApiResponse.error(code, message));
    }
}
