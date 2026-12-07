package com.teachdemo.product;

import static com.teachdemo.product.ProductData.ApiResponse.ok;

import com.teachdemo.product.ProductData.*;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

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
    ApiResponse<List<Row>> adminList(@RequestParam(required = false) Boolean active) {
        return ok(products.adminList(active));
    }

    @GetMapping(ADMIN + "/{id}")
    ApiResponse<Row> adminDetail(@PathVariable long id) { return ok(products.adminDetail(id)); }

    @PostMapping(ADMIN)
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<Row> create(@RequestBody Create request) { return ok(products.create(request)); }

    @PutMapping(ADMIN + "/{id}")
    ApiResponse<Row> edit(@PathVariable long id, @RequestBody Edit request) { return ok(products.edit(id, request)); }

    @PutMapping(ADMIN + "/{id}/status")
    ApiResponse<Row> status(@PathVariable long id, @RequestBody Status request) { return ok(products.status(id, request)); }

    @PutMapping(ADMIN + "/{id}/stock")
    ApiResponse<Row> stock(@PathVariable long id, @RequestBody Stock request) { return ok(products.stock(id, request)); }

    @ExceptionHandler(ProductException.class)
    ResponseEntity<ApiResponse<Void>> businessError(ProductException error) {
        return ResponseEntity.status(error.status).body(ApiResponse.error(error.code, error.getMessage()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ApiResponse<Void> invalidInput() { return ApiResponse.error("INVALID_INPUT", "请求参数格式无效"); }
}
