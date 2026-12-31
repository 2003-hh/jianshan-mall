package com.teachdemo.seckill.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teachdemo.seckill.dto.ApiResponse;
import com.teachdemo.seckill.service.ActivityException;
import com.teachdemo.seckill.integration.InternalClient;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class SeckillSecurity {
    @Bean
    SecurityFilterChain security(HttpSecurity http, @org.springframework.beans.factory.annotation.Value("${management.server.port}") int managementPort, InternalClient upstream, ObjectMapper json) throws Exception {
        var paths = PathPatternRequestMatcher.withDefaults();
        var admin = paths.matcher("/api/admin/seckill/**");
        var buyer = new org.springframework.security.web.util.matcher.OrRequestMatcher(
            paths.matcher("/api/mall/seckill/activities/{activityId}/products/{productId}/purchase"),
            paths.matcher("/api/mall/seckill/activities/{activityId}/products/{productId}/subscription"),
            paths.matcher("/api/mall/seckill/subscriptions"),paths.matcher("/api/mall/seckill/notifications/**"));
        http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .requestCache(cache -> cache.disable()).formLogin(form -> form.disable()).httpBasic(basic -> basic.disable())
            .logout(logout -> logout.disable())
            // The service owning MALL_SESSION validates its CSRF token.
            .csrf(csrf -> csrf.disable())
            .addFilterBefore(new OncePerRequestFilter() {
                @Override
                protected boolean shouldNotFilter(HttpServletRequest request) {
                    return !admin.matches(request) && !buyer.matches(request);
                }

                @Override
                protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                    InternalClient.Session session;
                    try {
                        session = upstream.authenticate(request, CsrfFilter.DEFAULT_CSRF_MATCHER.matches(request));
                        if (session.userId().isBlank())
                            throw new ActivityException(503, "SESSION_CHECK_UNAVAILABLE", "暂时无法校验登录状态");
                        if (buyer.matches(request) && !"CUSTOMER".equals(session.roleCode()))
                            throw new ActivityException(403, "FORBIDDEN", "请使用买家账号参与");
                        if (admin.matches(request) && !"ADMIN".equals(session.roleCode())) {
                            throw new ActivityException(403, "FORBIDDEN", "需要管理员权限");
                        }
                    } catch (ActivityException ex) {
                        response.setStatus(ex.status);
                        response.setContentType("application/json");
                        response.setCharacterEncoding("UTF-8");
                        json.writeValue(response.getWriter(), ApiResponse.error(ex.code, ex.getMessage()));
                        return;
                    }
                    request.setAttribute("defaultAddress",session.address());
                    var context = SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                        session.userId(), null, AuthorityUtils.createAuthorityList(
                            admin.matches(request) ? "ROLE_ADMIN" : "ROLE_CUSTOMER")));
                    SecurityContextHolder.setContext(context);
                    chain.doFilter(request, response);
                }
            }, AuthorizationFilter.class)
            .authorizeHttpRequests(auth -> auth.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers(request -> request.getLocalPort()==managementPort
                    && "GET".equals(request.getMethod()) && "/actuator/prometheus".equals(request.getRequestURI())).permitAll()
                .requestMatchers("/actuator/health").permitAll()
                .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/mall/seckill/activities",
                    "/api/mall/seckill/activities/*").permitAll()
                .requestMatchers(org.springframework.http.HttpMethod.POST, "/internal/seckill/display/products/*").permitAll()
                .requestMatchers(buyer).hasRole("CUSTOMER")
                .requestMatchers(admin).hasRole("ADMIN")
                .anyRequest().denyAll());
        return http.build();
    }
}
