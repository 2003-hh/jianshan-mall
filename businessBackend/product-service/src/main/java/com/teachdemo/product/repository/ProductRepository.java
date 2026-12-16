package com.teachdemo.product.repository;

import com.teachdemo.product.dto.ProductRequests.*;
import com.teachdemo.product.dto.ProductViews.Stats;
import com.teachdemo.product.dto.TradeProductFact;
import com.teachdemo.product.entity.NewProduct;
import com.teachdemo.product.entity.Product;
import java.math.BigDecimal;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ProductRepository {
    record CatalogQuery(String keyword, String category, BigDecimal minPrice, BigDecimal maxPrice, String sort,
                        int size, long offset) {}
    record AdminQuery(String keyword, String category, Long categoryId, Boolean active, int size, long offset) {}

    List<Product> browse(@Param("q") CatalogQuery query);
    long count(@Param("q") CatalogQuery query);
    List<String> categories();
    Product publicDetail(@Param("id") long id);
    List<TradeProductFact> tradeFacts(@Param("ids") List<Long> ids);
    List<TradeProductFact> lockTradeFacts(@Param("ids") List<Long> ids);
    List<Product> adminList(@Param("q") AdminQuery query);
    long adminCount(@Param("q") AdminQuery query);
    Stats adminStats();
    List<String> adminCategories();
    Product adminDetail(@Param("id") long id);
    void create(@Param("row") NewProduct row);
    int edit(@Param("id") long id, @Param("details") Edit details);
    int status(@Param("id") long id, @Param("change") Status change);
    int stock(@Param("id") long id, @Param("change") Stock change);
    boolean inSeckill(@Param("id") long id);
    int delete(@Param("id") long id, @Param("version") long version);
}
