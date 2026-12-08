package com.teachdemo.product.controller;

import static com.teachdemo.product.dto.ApiResponse.ok;

import com.teachdemo.product.dto.ApiResponse;
import com.teachdemo.product.dto.ProductRequests.*;
import com.teachdemo.product.dto.ProductViews.*;
import com.teachdemo.product.entity.Product;
import com.teachdemo.product.service.ProductService;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
class ProductController {
    private static final String CATALOG = "/api/mall/products";
    private static final String ADMIN = "/api/admin/products";
    private final ProductService products;

    ProductController(ProductService products) {
        this.products = products;
    }

    @GetMapping(CATALOG)
    ApiResponse<Page> browse(@RequestParam(required = false) String keyword,
        @RequestParam(required = false) String category, @RequestParam(required = false) BigDecimal minPrice,
        @RequestParam(required = false) BigDecimal maxPrice, @RequestParam(defaultValue = "idAsc") String sort,
        @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "8") int size) {
        return ok(products.browse(keyword, category, minPrice, maxPrice, sort, page, size));
    }

    @GetMapping("/api/mall/product-categories")
    ApiResponse<List<String>> categories() { return ok(products.categories()); }

    @GetMapping(CATALOG + "/{id}")
    ApiResponse<CatalogItem> publicDetail(@PathVariable long id) { return ok(products.publicDetail(id)); }

    @GetMapping(ADMIN)
    ApiResponse<AdminPage> adminList(@RequestParam(required = false) String keyword,
        @RequestParam(required = false) String category, @RequestParam(required = false) Long categoryId,
        @RequestParam(required = false) String active,
        @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "10") int size) {
        return ok(products.adminList(keyword, category, categoryId, active, page, size));
    }

    @GetMapping(ADMIN + "/{id}")
    ApiResponse<Product> adminDetail(@PathVariable long id) { return ok(products.adminDetail(id)); }

    @PostMapping(ADMIN)
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<Product> create(@RequestBody Create request) { return ok(products.create(request)); }

    @PutMapping(ADMIN + "/{id}")
    ApiResponse<Product> edit(@PathVariable long id, @RequestBody Edit request) { return ok(products.edit(id, request)); }

    @PutMapping(ADMIN + "/{id}/status")
    ApiResponse<Product> status(@PathVariable long id, @RequestBody Status request) { return ok(products.status(id, request)); }

    @PutMapping(ADMIN + "/{id}/stock")
    ApiResponse<Product> stock(@PathVariable long id, @RequestBody Stock request) { return ok(products.stock(id, request)); }

    @DeleteMapping(ADMIN + "/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long id, @RequestParam long version) { products.delete(id, version); }
}
