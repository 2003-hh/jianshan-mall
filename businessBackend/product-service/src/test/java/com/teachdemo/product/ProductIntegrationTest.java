package com.teachdemo.product;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.Cookie;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.teachdemo.product.security.AdminSessionVerifier;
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
    @MockitoBean AdminSessionVerifier verifier;

    @Test
    void publishingCatalogAndConcurrentInventoryUseSameProductRows() throws Exception {
        when(verifier.verify(any())).thenAnswer(invocation -> {
            jakarta.servlet.http.HttpServletRequest request = invocation.getArgument(0);
            return request.getCookies() == null ? AdminSessionVerifier.Access.UNAUTHORIZED : AdminSessionVerifier.Access.ALLOWED;
        });
        String marker = "QA-" + UUID.randomUUID();
        var initial = json.readTree(mvc.perform(asAdmin(get(ADMIN))).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.page").value(1)).andExpect(jsonPath("$.data.size").value(10))
            .andReturn().getResponse().getContentAsString()).path("data").path("stats");
        Map<String, Object> body = Map.of("code", marker, "name", marker, "category", marker,
            "price", 26.50, "stock", 1, "imageUrl", "/products/noise-cancelling-earbuds.png");
        try {
            jdbc.update("INSERT INTO product_category (name) VALUES (?)", marker);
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
            mvc.perform(asAdmin(get(ADMIN).param("active", "true").param("category", marker)))
                .andExpect(jsonPath("$.data.items").isEmpty()).andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.stats.total").value(initial.path("total").asInt() + 1))
                .andExpect(jsonPath("$.data.stats.inactive").value(initial.path("inactive").asInt() + 1))
                .andExpect(jsonPath("$.data.categories", hasItem(marker)));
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
            JsonNode all = adminPage(get(ADMIN));
            assertTrue(all.path("stats").path("active").asLong() > 0);
            assertTrue(all.path("stats").path("inactive").asLong() > 0);
            assertStatusPages(true, all.path("stats").path("active").asLong());
            assertStatusPages(false, all.path("stats").path("inactive").asLong());
            mvc.perform(asAdmin(get(ADMIN).param("keyword", marker).param("category", marker).param("active", "true")))
                .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].id").value(id))
                .andExpect(jsonPath("$.data.items[0].active").value(true));
            mvc.perform(asAdmin(get(ADMIN).param("keyword", marker).param("category", marker).param("active", "false")))
                .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].id").value(secondId))
                .andExpect(jsonPath("$.data.items[0].active").value(false));
            mvc.perform(asAdmin(get(ADMIN).param("category", marker).param("size", "1")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.items[0].id").value(secondId));
            mvc.perform(asAdmin(get(ADMIN).param("category", marker).param("size", "1").param("page", "2")))
                .andExpect(jsonPath("$.data.items[0].id").value(id));
            mvc.perform(asAdmin(get(ADMIN).param("keyword", marker + "-second").param("active", "false")))
                .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].id").value(secondId))
                .andExpect(jsonPath("$.data.categories").isArray()).andExpect(jsonPath("$.data.stats.total").isNumber());
            mvc.perform(asAdmin(get(ADMIN).param("category", marker).param("page", "99")))
                .andExpect(jsonPath("$.data.total").value(2)).andExpect(jsonPath("$.data.items").isEmpty());
            mvc.perform(asAdmin(get(ADMIN).param("size", "101"))).andExpect(status().isBadRequest());
            mvc.perform(asAdmin(get(ADMIN).param("page", "0"))).andExpect(status().isBadRequest());
            mvc.perform(asAdmin(get(ADMIN).param("active", "invalid"))).andExpect(status().isBadRequest());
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
            mvc.perform(asAdmin(delete(admin).param("version", "3")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PRODUCT_STILL_ACTIVE"));
            mvc.perform(asAdmin(get(ADMIN).param("keyword", marker + "-second")))
                .andExpect(jsonPath("$.data.stats.active").value(initial.path("active").asInt() + 2))
                .andExpect(jsonPath("$.data.stats.soldOut").value(initial.path("soldOut").asInt() + 1));
            mvc.perform(asAdmin(put(admin + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":false,\"version\":3}"))).andExpect(status().isOk());
            mvc.perform(get(detail)).andExpect(status().isNotFound());
            mvc.perform(asAdmin(delete(admin).param("version", "3")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
            mvc.perform(asAdmin(delete(admin).param("version", "4"))).andExpect(status().isNoContent());
            mvc.perform(asAdmin(get(admin))).andExpect(status().isNotFound());
            mvc.perform(asAdmin(delete(admin).param("version", "5"))).andExpect(status().isNotFound());
            assertEquals(5, jdbc.queryForObject(
                "SELECT version FROM product WHERE id = ? AND deleted_at IS NOT NULL", Integer.class, id));
            mvc.perform(get(PUBLIC).param("minPrice", "2").param("maxPrice", "1")).andExpect(status().isBadRequest());
        } finally {
            jdbc.update("DELETE FROM product WHERE code IN (?, ?)", marker, marker + "-second");
            jdbc.update("DELETE FROM product_category WHERE name = ?", marker);
        }
    }

    private int stock(String path, int version) throws Exception {
        return mvc.perform(asAdmin(put(path + "/stock").contentType(MediaType.APPLICATION_JSON)
            .content("{\"stock\":0,\"version\":" + version + "}"))).andReturn().getResponse().getStatus();
    }

    private JsonNode adminPage(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc.perform(asAdmin(request)).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString()).path("data");
    }

    private void assertStatusPages(boolean active, long expected) throws Exception {
        long seen = 0;
        for (int page = 1; (page - 1L) * 100 < expected; page++) {
            JsonNode data = adminPage(get(ADMIN).param("active", Boolean.toString(active))
                .param("page", Integer.toString(page)).param("size", "100"));
            assertEquals(expected, data.path("total").asLong());
            for (JsonNode item : data.path("items")) {
                assertEquals(active, item.path("active").asBoolean(false));
                seen++;
            }
        }
        assertEquals(expected, seen);
    }

    private MockHttpServletRequestBuilder asAdmin(MockHttpServletRequestBuilder builder) {
        return builder.cookie(new Cookie("MALL_SESSION", "mock-session"));
    }
}
