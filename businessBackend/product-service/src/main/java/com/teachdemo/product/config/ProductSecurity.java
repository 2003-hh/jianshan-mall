package com.teachdemo.product.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teachdemo.product.dto.ApiResponse;
import com.teachdemo.product.security.AdminSessionVerifier;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class ProductSecurity {
    @Bean
    SecurityFilterChain security(HttpSecurity http, @org.springframework.beans.factory.annotation.Value("${management.server.port}") int managementPort, ObjectMapper json, AdminSessionVerifier verifier) throws Exception {
        var paths = PathPatternRequestMatcher.withDefaults();
        var adminPaths = new OrRequestMatcher(paths.matcher("/api/admin/products/**"),
            paths.matcher("/api/admin/product-categories/**"));
        http.formLogin(form -> form.disable())
            .httpBasic(basic -> basic.disable())
            .logout(logout -> logout.disable())
            .requestCache(cache -> cache.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            // The service owning MALL_SESSION validates the corresponding CSRF token.
            .csrf(csrf -> csrf.disable())
            .addFilterBefore(new OncePerRequestFilter() {
                @Override
                protected boolean shouldNotFilter(HttpServletRequest request) {
                    return !adminPaths.matches(request);
                }

                @Override
                protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                    var access = verifier.verify(request);
                    if (access != AdminSessionVerifier.Access.ALLOWED) {
                        response.setStatus(access.status);
                        response.setContentType("application/json");
                        response.setCharacterEncoding("UTF-8");
                        json.writeValue(response.getWriter(), ApiResponse.error(access.name(), access.message));
                        return;
                    }
                    var context = SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                        "verified-mall-admin", null, AuthorityUtils.createAuthorityList("ROLE_ADMIN")));
                    SecurityContextHolder.setContext(context);
                    chain.doFilter(request, response);
                }
            }, AuthorizationFilter.class)
            .authorizeHttpRequests(auth -> auth
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers(request -> request.getLocalPort()==managementPort
                    && "GET".equals(request.getMethod()) && "/actuator/prometheus".equals(request.getRequestURI())).permitAll()
                .requestMatchers(HttpMethod.GET, "/api/mall/products", "/api/mall/products/**",
                    "/api/mall/product-categories", "/actuator/health").permitAll()
                .requestMatchers(HttpMethod.POST, "/internal/trade/products").permitAll()
                .requestMatchers("/internal/seckill/stock/**", "/internal/trade/stock/**").permitAll()
                .requestMatchers(adminPaths).hasRole("ADMIN")
                .anyRequest().denyAll());
        return http.build();
    }
}
