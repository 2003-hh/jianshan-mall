package com.teachdemo.product.service;

import com.teachdemo.product.dto.CategoryData.*;
import com.teachdemo.product.repository.CategoryRepository;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CategoryService {
    private final CategoryRepository categories;

    CategoryService(CategoryRepository categories) {
        this.categories = categories;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page list(String keyword, int page, int size) {
        ProductService.checkPage(page, size);
        String text = ProductService.text(keyword, 255, false);
        long total = categories.count(text);
        long offset = (long) (page - 1) * size;
        return new Page(offset >= total ? List.of() : categories.list(text, size, offset), total, page, size);
    }

    @Transactional
    public Item create(String rawName) {
        String name = ProductService.text(rawName, 255, true);
        try {
            categories.insert(name);
        } catch (DuplicateKeyException ex) {
            throw nameTaken();
        }
        return categories.findByName(name);
    }

    @Transactional
    public Item rename(long id, Write request) {
        ProductService.checkVersion(request.version());
        String name = ProductService.text(request.name(), 255, true);
        Item current = lockAtVersion(id, request.version());
        try {
            if (categories.rename(id, name, request.version()) == 0) throw ProductException.stale();
        } catch (DuplicateKeyException ex) {
            throw nameTaken();
        }
        if (!name.equals(current.name())) categories.syncProductNames(id, name, current.name());
        return categories.find(id);
    }

    @Transactional
    public void delete(long id, long version) {
        ProductService.checkVersion(version);
        Item current = lockAtVersion(id, version);
        if (categories.find(id).productCount() > 0) throw inUse();
        try {
            if (categories.delete(current.id(), version) == 0) throw ProductException.stale();
        } catch (DataIntegrityViolationException ex) {
            throw inUse();
        }
    }

    Selection selectForProduct(Long id, String legacyName) {
        if (id != null && id <= 0) throw ProductException.invalid("分类 ID 无效");
        Selection selected = id == null
            ? categories.shareByName(ProductService.text(legacyName, 255, true))
            : categories.shareById(id);
        if (selected == null) throw missing();
        return selected;
    }

    private Item lockAtVersion(long id, long version) {
        Item current = categories.lock(id);
        if (current == null) throw missing();
        if (current.version() != version) throw ProductException.stale();
        return current;
    }

    private static ProductException missing() {
        return new ProductException(HttpStatus.NOT_FOUND, "CATEGORY_NOT_FOUND", "商品分类不存在");
    }

    private static ProductException nameTaken() {
        return new ProductException(HttpStatus.CONFLICT, "CATEGORY_NAME_TAKEN", "分类名称已存在");
    }

    private static ProductException inUse() {
        return new ProductException(HttpStatus.CONFLICT, "CATEGORY_IN_USE", "仍有商品引用该分类");
    }
}
