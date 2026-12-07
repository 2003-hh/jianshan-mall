package com.teachdemo.personal.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;

public class ConsumerSession {

    private final HttpSessionSecurityContextRepository contexts;
    private final HttpSessionCsrfTokenRepository csrfTokens;
    private final String cookieName;
    private final boolean secureCookie;

    public ConsumerSession(HttpSessionSecurityContextRepository contexts, HttpSessionCsrfTokenRepository csrfTokens,
                           String cookieName, boolean secureCookie) {
        this.contexts = contexts;
        this.csrfTokens = csrfTokens;
        this.cookieName = cookieName;
        this.secureCookie = secureCookie;
    }

    public void login(String userId, HttpServletRequest request, HttpServletResponse response) {
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
            userId, null, List.of(new SimpleGrantedAuthority("ROLE_CONSUMER")));
        new ChangeSessionIdAuthenticationStrategy().onAuthentication(authentication, request, response);
        csrfTokens.saveToken(null, request, response);

        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
    }

    public void logout(HttpServletRequest request, HttpServletResponse response) {
        new SecurityContextLogoutHandler().logout(request, response, SecurityContextHolder.getContext().getAuthentication());
        var expired = ResponseCookie.from(cookieName, "").path("/").maxAge(0)
            .httpOnly(true).sameSite("Lax").secure(secureCookie).build();
        response.addHeader(HttpHeaders.SET_COOKIE, expired.toString());
    }
}
