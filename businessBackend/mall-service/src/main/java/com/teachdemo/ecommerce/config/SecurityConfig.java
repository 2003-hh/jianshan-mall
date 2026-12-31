package com.teachdemo.ecommerce.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.teachdemo.ecommerce.dto.common.ApiResponse;
import com.teachdemo.ecommerce.security.AgentServiceAuthenticationFilter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, ObjectMapper objectMapper,
                                                   AgentServiceAuthenticationFilter agentServiceAuthenticationFilter)
        throws Exception {
        http.csrf(csrf -> csrf.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .formLogin(form -> form.disable())
            .httpBasic(basic -> basic.disable())
            .exceptionHandling(exceptions -> exceptions
                .authenticationEntryPoint((request, response, authException) ->
                    writeJson(response, HttpServletResponse.SC_UNAUTHORIZED,
                        ApiResponse.error("UNAUTHORIZED", "请先登录"), objectMapper))
                .accessDeniedHandler((request, response, accessDeniedException) ->
                    writeJson(response, HttpServletResponse.SC_FORBIDDEN,
                        ApiResponse.error("FORBIDDEN", "当前账号无权访问该资源"), objectMapper)))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/api/agent/private/**").hasRole("AGENT_BRIDGE")
                .requestMatchers(HttpMethod.GET, "/api/orders/{orderNo}", "/api/after-sale/requests")
                .hasRole("AGENT_SERVICE")
                .anyRequest().permitAll())
            .addFilterBefore(agentServiceAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
        http.logout(logout -> logout.disable());
        return http.build();
    }

    private static void writeJson(HttpServletResponse response, int status, ApiResponse<?> body,
                                  ObjectMapper objectMapper) throws java.io.IOException {
        response.setStatus(status);
        response.setCharacterEncoding("UTF-8");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), body);
    }
}
