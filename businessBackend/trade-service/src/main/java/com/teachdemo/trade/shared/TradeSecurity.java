package com.teachdemo.trade.shared;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teachdemo.trade.cart.TradeData;
import com.teachdemo.trade.integration.UpstreamClient;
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
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class TradeSecurity {
    @Bean
    SecurityFilterChain security(HttpSecurity http, @org.springframework.beans.factory.annotation.Value("${management.server.port}") int managementPort, UpstreamClient upstream, ObjectMapper json) throws Exception {
        var paths = PathPatternRequestMatcher.withDefaults();
        var admin = new OrRequestMatcher(paths.matcher("/api/admin/orders/**"), paths.matcher("/api/admin/support/**"),
            paths.matcher("/api/admin/after-sales/**"));
        var trade = new OrRequestMatcher(paths.matcher("/api/mall/cart/**"), paths.matcher("/api/mall/checkout/preview"),
            paths.matcher("/api/mall/orders/**"), paths.matcher("/api/mall/support/**"),
            paths.matcher("/api/mall/after-sales/**"), admin);
        http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .requestCache(cache -> cache.disable()).formLogin(form -> form.disable()).httpBasic(basic -> basic.disable())
            .logout(logout -> logout.disable())
            // The service owning MALL_SESSION validates its CSRF token.
            .csrf(csrf -> csrf.disable())
            .addFilterBefore(new OncePerRequestFilter() {
                @Override
                protected boolean shouldNotFilter(HttpServletRequest request) {
                    return !trade.matches(request);
                }

                @Override
                protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                    com.teachdemo.trade.cart.TradeData.Session session;
                    try {
                        session = upstream.authenticate(request, CsrfFilter.DEFAULT_CSRF_MATCHER.matches(request));
                        if (admin.matches(request) && !"ADMIN".equals(session.roleCode())) {
                            throw new TradeException(org.springframework.http.HttpStatus.FORBIDDEN, "FORBIDDEN", "需要管理员权限");
                        }
                    } catch (TradeException ex) {
                        response.setStatus(ex.status().value());
                        response.setContentType("application/json");
                        response.setCharacterEncoding("UTF-8");
                        json.writeValue(response.getWriter(), ApiResponse.error(ex.code(), ex.getMessage()));
                        return;
                    }
                    var context = SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                        session.userId(), null, AuthorityUtils.createAuthorityList(
                            admin.matches(request) ? "ROLE_ADMIN" : "ROLE_CONSUMER")));
                    SecurityContextHolder.setContext(context);
                    chain.doFilter(request, response);
                }
            }, AuthorizationFilter.class)
            .authorizeHttpRequests(auth -> auth.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers(request -> request.getLocalPort()==managementPort
                    && "GET".equals(request.getMethod()) && "/actuator/prometheus".equals(request.getRequestURI())).permitAll()
                .requestMatchers("/actuator/health").permitAll()
                .requestMatchers(admin).hasRole("ADMIN")
                .requestMatchers(trade).hasRole("CONSUMER").anyRequest().denyAll());
        return http.build();
    }
}
