package com.teachdemo.product.controller;

import static com.teachdemo.product.dto.ApiResponse.ok;

import com.teachdemo.product.dto.ApiResponse;
import com.teachdemo.product.dto.CategoryData.*;
import com.teachdemo.product.service.CategoryService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/product-categories")
class CategoryController {
    private final CategoryService categories;

    CategoryController(CategoryService categories) {
        this.categories = categories;
    }

    @GetMapping
    ApiResponse<Page> list(@RequestParam(required = false) String keyword,
                           @RequestParam(defaultValue = "1") int page,
                           @RequestParam(defaultValue = "10") int size) {
        return ok(categories.list(keyword, page, size));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<Item> create(@RequestBody Write request) {
        return ok(categories.create(request.name()));
    }

    @PutMapping("/{id}")
    ApiResponse<Item> rename(@PathVariable long id, @RequestBody Write request) {
        return ok(categories.rename(id, request));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long id, @RequestParam long version) {
        categories.delete(id, version);
    }
}
