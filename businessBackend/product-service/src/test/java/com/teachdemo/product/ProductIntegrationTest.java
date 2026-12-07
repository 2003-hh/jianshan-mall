package com.teachdemo.product;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = {"spring.cloud.nacos.discovery.enabled=false", "spring.cloud.nacos.config.enabled=false"})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "PRODUCT_MYSQL_TEST", matches = "true")
class ProductIntegrationTest {

    private static final String ADMIN = "/api/admin/products";
    private static final String PUBLIC = "/api/mall/products";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;

    @Test
    void publishingCatalogAndConcurrentInventoryUseSameProductRows() throws Exception {
        String marker = "QA-" + UUID.randomUUID();
        Map<String, Object> body = Map.of("code", marker, "name", marker, "category", marker,
            "price", 26.50, "stock", 1, "imageUrl", "/products/noise-cancelling-earbuds.png");
        try {
            mvc.perform(post(ADMIN).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                .andExpect(status().isUnauthorized());
            mvc.perform(asAdmin(post(ADMIN).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.version").value(0));
            mvc.perform(asAdmin(post(ADMIN).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body))))
                .andExpect(status().isConflict());
            long id = jdbc.queryForObject("SELECT id FROM product WHERE code = ?", Long.class, marker);
            String detail = PUBLIC + "/" + id;
            String admin = ADMIN + "/" + id;
            mvc.perform(asAdmin(get(admin))).andExpect(status().isOk()).andExpect(jsonPath("$.data.active").value(false));
            mvc.perform(get(detail)).andExpect(status().isNotFound());
            mvc.perform(asAdmin(put(admin + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":true,\"version\":0}"))).andExpect(status().isOk());
            mvc.perform(get(PUBLIC).param("keyword", marker).param("category", marker)
                    .param("minPrice", "26.50").param("maxPrice", "26.50").param("sort", "priceDesc").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1));
            mvc.perform(get("/api/mall/product-categories")).andExpect(status().isOk());
            mvc.perform(get(detail)).andExpect(status().isOk()).andExpect(jsonPath("$.data.purchasable").value(true));
            mvc.perform(asAdmin(put(admin).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("name", marker, "category", marker, "price", "26.50",
                    "description", "Updated", "imageUrl", body.get("imageUrl"), "version", 1)))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.stock").value(1))
                .andExpect(jsonPath("$.data.version").value(2));
            var secondProduct = new HashMap<>(body);
            secondProduct.put("code", marker + "-second");
            mvc.perform(asAdmin(post(ADMIN).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(secondProduct)))).andExpect(status().isCreated());
            long secondId = jdbc.queryForObject("SELECT id FROM product WHERE code = ?", Long.class, marker + "-second");
            mvc.perform(asAdmin(put(ADMIN + "/" + secondId + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":true,\"version\":0}"))).andExpect(status().isOk());
            mvc.perform(get(PUBLIC).param("category", marker).param("sort", "priceDesc").param("size", "1"))
                .andExpect(jsonPath("$.data.total").value(2)).andExpect(jsonPath("$.data.items[0].id").value(id));
            mvc.perform(get(PUBLIC).param("category", marker).param("sort", "priceDesc").param("size", "1").param("page", "2"))
                .andExpect(jsonPath("$.data.items[0].id").value(secondId));
            mvc.perform(asAdmin(put(admin + "/stock").contentType(MediaType.APPLICATION_JSON)
                .content("{\"stock\":-1,\"version\":2}"))).andExpect(status().isBadRequest());
            var executor = Executors.newFixedThreadPool(2);
            try {
                var first = executor.submit(() -> stock(admin, 2));
                var second = executor.submit(() -> stock(admin, 2));
                assertEquals(609, first.get() + second.get());
            } finally {
                executor.shutdownNow();
            }
            mvc.perform(get(detail)).andExpect(status().isOk()).andExpect(jsonPath("$.data.purchasable").value(false));
            mvc.perform(asAdmin(put(admin + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":false,\"version\":3}"))).andExpect(status().isOk());
            mvc.perform(get(detail)).andExpect(status().isNotFound());
            mvc.perform(get(PUBLIC).param("minPrice", "2").param("maxPrice", "1")).andExpect(status().isBadRequest());
        } finally {
            jdbc.update("DELETE FROM product WHERE code IN (?, ?)", marker, marker + "-second");
        }
    }

    private int stock(String path, int version) throws Exception {
        return mvc.perform(asAdmin(put(path + "/stock").contentType(MediaType.APPLICATION_JSON)
            .content("{\"stock\":0,\"version\":" + version + "}"))).andReturn().getResponse().getStatus();
    }

    private MockHttpServletRequestBuilder asAdmin(MockHttpServletRequestBuilder builder) {
        MockHttpSession session = new MockHttpSession();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
            "test-admin", null, AuthorityUtils.createAuthorityList("ROLE_ADMIN")));
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSession(session);
        var csrf = new HttpSessionCsrfTokenRepository();
        var token = csrf.generateToken(request);
        var response = new MockHttpServletResponse();
        csrf.saveToken(token, request, response);
        new XorCsrfTokenRequestAttributeHandler().handle(request, response, () -> token);
        var masked = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        return builder.session(session).header(masked.getHeaderName(), masked.getToken());
    }
}
