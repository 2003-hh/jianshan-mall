package com.teachdemo.ecommerce.repository;

import com.teachdemo.ecommerce.entity.Product;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Param;

public interface ProductRepository {

    List<Product> findByNameContainingIgnoreCaseOrDescriptionContainingIgnoreCase(@Param("nameKeyword") String nameKeyword, @Param("descriptionKeyword") String descriptionKeyword);

    Optional<Product> findById(@Param("id") Long id);

    Optional<Product> findHistoricalById(@Param("id") Long id);

    List<Product> findAll();
}
