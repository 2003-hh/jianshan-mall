package com.teachdemo.product.service;

import com.teachdemo.product.dto.ProductRequests.*;
import com.teachdemo.product.dto.ProductViews.*;
import com.teachdemo.product.entity.NewProduct;
import com.teachdemo.product.entity.Product;
import com.teachdemo.product.repository.ProductRepository;
import com.teachdemo.product.repository.ProductRepository.AdminQuery;
import com.teachdemo.product.repository.ProductRepository.CatalogQuery;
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
public class ProductService {
    private static final Set<String> SORTS = Set.of("idAsc", "priceAsc", "priceDesc");
    private final ProductRepository products;
    private final CategoryService categories;

    private final org.springframework.context.ApplicationEventPublisher events;

    ProductService(ProductRepository products, CategoryService categories,
                   org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
        this.products = products;
        this.categories = categories;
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
        CatalogQuery query = new CatalogQuery(text(keyword, 255, false), text(category, 255, false), min, max,
            sort, size, (long) (page - 1) * size);
        return new Page(products.browse(query).stream().map(CatalogItem::from).toList(), products.count(query), page, size);
    }

    public List<String> categories() {
        return products.categories();
    }

    public CatalogItem publicDetail(long id) {
        Product product = products.publicDetail(id);
        if (product == null) throw ProductException.missing();
        return CatalogItem.from(product);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdminPage adminList(String keyword, String category, Long categoryId, String active, int page, int size) {
        checkPage(page, size);
        if (categoryId != null && categoryId <= 0) throw ProductException.invalid("分类 ID 无效");
        Boolean activeFilter = null;
        if (active != null) {
            activeFilter = switch (active) {
                case "true" -> true;
                case "false" -> false;
                default -> throw ProductException.invalid("active 必须为 true 或 false");
            };
        }
        AdminQuery query = new AdminQuery(text(keyword, 255, false), text(category, 255, false),
            categoryId, activeFilter, size, (long) (page - 1) * size);
        long total = products.adminCount(query);
        List<Product> items = query.offset() >= total ? List.of() : products.adminList(query);
        return new AdminPage(items, total, page, size, products.adminStats(), products.adminCategories());
    }

    public Product adminDetail(long id) {
        Product product = products.adminDetail(id);
        if (product == null) throw ProductException.missing();
        return product;
    }

    @Transactional
    public Product create(Create data) {
        checkStock(data.stock());
        Edit details = productDetails(new Edit(data.name(), data.category(), data.description(), data.highlights(),
            data.imageUrl(), data.price(), null, data.categoryId()));
        NewProduct row = new NewProduct(new Create(text(data.code(), 255, true), details.name(), details.category(),
            details.description(), details.highlights(), details.imageUrl(), details.price(), data.stock(), details.categoryId()));
        try {
            products.create(row);
        } catch (DuplicateKeyException ex) {
            throw new ProductException(HttpStatus.CONFLICT, "CODE_TAKEN", "商品编码已存在");
        }
        return adminDetail(row.getId());
    }

    @Transactional
    public Product edit(long id, Edit data) {
        checkVersion(data.version());
        var result = updated(id, products.edit(id, productDetails(data)));
        events.publishEvent(new DisplayNotifier.ProductChanged(id));
        return result;
    }

    // 与发布共用商品行锁，拿锁后再读最新场次，防止下架与发布同时通过。
    private void protectActivity(long id) {
        products.lockTradeFacts(List.of(id));
        if (products.inSeckill(id))
            throw new ProductException(HttpStatus.CONFLICT, "PRODUCT_IN_SECKILL", "请先取消或结束关联秒杀活动");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Product status(long id, Status change) {
        checkVersion(change.version());
        if (change.active() == null) throw ProductException.invalid("请选择上架状态");
        if (!change.active()) protectActivity(id);
        Product row = adminDetail(id);
        if (row.version() != change.version()) throw ProductException.stale();
        if (change.active()) {
            text(row.code(), 255, true);
            details(new Edit(row.name(), row.category(), row.description(), row.highlights(),
                row.imageUrl(), row.price(), null, row.categoryId()));
            checkStock(row.stock());
        }
        return updated(id, products.status(id, change));
    }

    @Transactional
    public Product stock(long id, Stock change) {
        checkVersion(change.version());
        checkStock(change.stock());
        return updated(id, products.stock(id, change));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(long id, long version) {
        checkVersion(version);
        protectActivity(id);
        if (products.delete(id, version) == 1) {
            events.publishEvent(new DisplayNotifier.ProductChanged(id));
            return;
        }
        Product product = adminDetail(id);
        if (product.version() != version) throw ProductException.stale();
        throw new ProductException(HttpStatus.CONFLICT, "PRODUCT_STILL_ACTIVE", "请先下架商品再删除");
    }

    private Edit productDetails(Edit data) {
        var category = categories.selectForProduct(data.categoryId(), data.category());
        return details(new Edit(data.name(), category.name(), data.description(), data.highlights(),
            data.imageUrl(), data.price(), data.version(), category.id()));
    }

    private Product updated(long id, int affected) {
        Product current = adminDetail(id);
        if (affected == 0) throw ProductException.stale();
        return current;
    }

    private static Edit details(Edit data) {
        String image = text(data.imageUrl(), 255, true);
        if (!validImage(image)) throw ProductException.invalid("主图须为 /products/ 文件路径或 HTTP(S) URL");
        if (!validPrice(data.price(), true)) throw ProductException.invalid("售价须为正数，最多两位小数");
        return new Edit(text(data.name(), 255, true), text(data.category(), 255, true),
            text(data.description(), 1000, false), data.highlights() == null ? null : normalizeHighlights(data.highlights()),
            image, data.price(), data.version(), data.categoryId());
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

    static String text(String value, int max, boolean required) {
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

    static void checkVersion(Long version) {
        if (version == null || version < 0) throw ProductException.invalid("版本号无效");
    }

    static void checkPage(int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw ProductException.invalid("页码或每页数量无效");
    }

    private static void checkStock(Integer stock) {
        if (stock == null || stock < 0) throw ProductException.invalid("库存须为非负整数");
    }
}
