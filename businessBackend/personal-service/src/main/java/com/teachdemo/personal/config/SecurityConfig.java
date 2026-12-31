package com.teachdemo.personal.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teachdemo.personal.dto.common.ApiResponse;
import com.teachdemo.personal.repository.UserAccountRepository;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;

@Configuration
public class SecurityConfig {

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    HttpSessionSecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    HttpSessionCsrfTokenRepository csrfTokenRepository() {
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    ConsumerSession consumerSession(HttpSessionSecurityContextRepository contexts,
                                    HttpSessionCsrfTokenRepository csrfTokens,
                                    @Value("${server.servlet.session.cookie.name}") String cookieName,
                                    @Value("${server.servlet.session.cookie.secure}") boolean secureCookie) {
        return new ConsumerSession(contexts, csrfTokens, cookieName, secureCookie);
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, @org.springframework.beans.factory.annotation.Value("${management.server.port}") int managementPort, ObjectMapper json,
                                            HttpSessionSecurityContextRepository contexts,
                                            HttpSessionCsrfTokenRepository csrfTokens,
                                            UserAccountRepository accounts, ConsumerSession sessions) throws Exception {
        http.securityContext(context -> context.securityContextRepository(contexts))
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
            .csrf(csrf -> csrf.csrfTokenRepository(csrfTokens))
            .exceptionHandling(errors -> errors
                .authenticationEntryPoint((request, response, exception) ->
                    writeError(json, response, 401, "UNAUTHORIZED", "请先登录"))
                .accessDeniedHandler((request, response, exception) -> {
                    if (exception instanceof CsrfException) {
                        writeError(json, response, 403, "INVALID_CSRF_TOKEN", "请重新获取 CSRF 令牌");
                    } else {
                        writeError(json, response, 403, "FORBIDDEN", "当前账号无权访问该资源");
                    }
                }))
            .requestCache(cache -> cache.disable())
            .formLogin(form -> form.disable())
            .httpBasic(basic -> basic.disable())
            .logout(logout -> logout.disable())
            .authorizeHttpRequests(auth -> auth
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers(request -> request.getLocalPort()==managementPort
                    && "GET".equals(request.getMethod()) && "/actuator/prometheus".equals(request.getRequestURI())).permitAll()
                .requestMatchers(HttpMethod.GET, "/api/mall/auth/csrf", "/actuator/health").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/mall/auth/register", "/api/mall/auth/login").permitAll()
                .requestMatchers("/api/mall/auth/**", "/api/mall/addresses", "/api/mall/addresses/**",
                    "/internal/product-admin/session", "/internal/trade/session").hasRole("CONSUMER")
                .anyRequest().denyAll())
            .addFilterBefore((request, response, chain) -> {
                var authentication = SecurityContextHolder.getContext().getAuthentication();
                if (authentication instanceof UsernamePasswordAuthenticationToken
                    && !"ACTIVE".equals(accounts.findStatus(authentication.getName()))) {
                    var httpRequest = (HttpServletRequest) request;
                    var httpResponse = (HttpServletResponse) response;
                    sessions.logout(httpRequest, httpResponse);
                    writeError(json, httpResponse, 401, "UNAUTHORIZED", "请先登录");
                    return;
                }
                chain.doFilter(request, response);
            }, AuthorizationFilter.class);
        return http.build();
    }

    private static void writeError(ObjectMapper json, HttpServletResponse response, int status,
                                   String code, String message) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding("UTF-8");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(response.getWriter(), ApiResponse.error(code, message));
    }
}
