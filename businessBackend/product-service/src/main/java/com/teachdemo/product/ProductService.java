package com.teachdemo.product;

import com.teachdemo.product.ProductData.*;
import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ProductService {
    private static final Set<String> SORTS = Set.of("idAsc", "priceAsc", "priceDesc");
    private final ProductRepository products;

    ProductService(ProductRepository products) {
        this.products = products;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page browse(String keyword, String category, BigDecimal min, BigDecimal max, String sort, int page, int size) {
        if (page < 1 || size < 1 || size > 100 || !SORTS.contains(sort)) {
            throw ProductException.invalid("页码、每页数量或排序无效");
        }
        if ((min != null && !validPrice(min, false)) || (max != null && !validPrice(max, false))
            || (min != null && max != null && min.compareTo(max) > 0)) {
            throw ProductException.invalid("价格区间无效");
        }
        Query query = new Query(text(keyword, 255, false), text(category, 255, false), min, max,
            sort, size, (long) (page - 1) * size);
        return new Page(products.browse(query).stream().map(Row::publicView).toList(), products.count(query), page, size);
    }

    public List<String> categories() {
        return products.categories();
    }

    public CatalogItem publicDetail(long id) {
        Row product = products.publicDetail(id);
        if (product == null) throw ProductException.missing();
        return product.publicView();
    }

    public List<Row> adminList(Boolean active) {
        return products.adminList(active);
    }

    public Row adminDetail(long id) {
        Row product = products.adminDetail(id);
        if (product == null) throw ProductException.missing();
        return product;
    }

    @Transactional
    public Row create(Create data) {
        checkStock(data.stock());
        Edit details = details(new Edit(data.name(), data.category(), data.description(), data.highlights(),
            data.imageUrl(), data.price(), null));
        NewRow row = new NewRow(new Create(text(data.code(), 255, true), details.name(), details.category(),
            details.description(), details.highlights(), details.imageUrl(), details.price(), data.stock()));
        try {
            products.create(row);
        } catch (DuplicateKeyException ex) {
            throw new ProductException(HttpStatus.CONFLICT, "CODE_TAKEN", "商品编码已存在");
        }
        return adminDetail(row.getId());
    }

    @Transactional
    public Row edit(long id, Edit data) {
        checkVersion(data.version());
        return updated(id, products.edit(id, details(data)));
    }

    @Transactional
    public Row status(long id, Status change) {
        checkVersion(change.version());
        if (change.active() == null) throw ProductException.invalid("请选择上架状态");
        Row row = adminDetail(id);
        if (row.version() != change.version()) throw ProductException.stale();
        if (change.active()) {
            text(row.code(), 255, true);
            details(new Edit(row.name(), row.category(), row.description(), row.highlights(),
                row.imageUrl(), row.price(), null));
            checkStock(row.stock());
        }
        return updated(id, products.status(id, change));
    }

    @Transactional
    public Row stock(long id, Stock change) {
        checkVersion(change.version());
        checkStock(change.stock());
        return updated(id, products.stock(id, change));
    }

    private Row updated(long id, int affected) {
        Row current = adminDetail(id);
        if (affected == 0) throw ProductException.stale();
        return current;
    }

    private static Edit details(Edit data) {
        String image = text(data.imageUrl(), 255, true);
        if (!validImage(image)) throw ProductException.invalid("主图须为 /products/ 文件路径或 HTTP(S) URL");
        if (!validPrice(data.price(), true)) throw ProductException.invalid("售价须为正数，最多两位小数");
        return new Edit(text(data.name(), 255, true), text(data.category(), 255, true),
            text(data.description(), 1000, false), data.highlights() == null ? null : normalizeHighlights(data.highlights()),
            image, data.price(), data.version());
    }

    private static String normalizeHighlights(String value) {
        String clean = text(value, 255, false);
        return clean == null ? "" : clean;
    }

    private static boolean validImage(String value) {
        if (value.matches("/products/[a-zA-Z0-9_.-]+") && !value.endsWith("/.") && !value.endsWith("/..")) return true;
        try {
            URI uri = URI.create(value);
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                && uri.getHost() != null;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static String text(String value, int max, boolean required) {
        String clean = value == null ? "" : value.strip();
        if (clean.length() > max || (required && clean.isEmpty())) {
            throw ProductException.invalid("文本字段为空或超出长度");
        }
        return clean.isEmpty() ? null : clean;
    }

    private static boolean validPrice(BigDecimal value, boolean positive) {
        return value != null && value.signum() >= (positive ? 1 : 0) && value.scale() <= 2
            && (long) value.precision() - value.scale() <= 36;
    }

    private static void checkVersion(Long version) {
        if (version == null || version < 0) throw ProductException.invalid("版本号无效");
    }

    private static void checkStock(Integer stock) {
        if (stock == null || stock < 0) throw ProductException.invalid("库存须为非负整数");
    }
}
