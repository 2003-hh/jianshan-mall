package com.teachdemo.product;

import com.teachdemo.product.ProductData.*;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface ProductRepository {
    List<Row> browse(@Param("q") Query query);
    long count(@Param("q") Query query);
    List<String> categories();
    Row publicDetail(@Param("id") long id);
    List<Row> adminList(@Param("active") Boolean active);
    Row adminDetail(@Param("id") long id);
    void create(@Param("row") NewRow row);
    int edit(@Param("id") long id, @Param("details") Edit details);
    int status(@Param("id") long id, @Param("change") Status change);
    int stock(@Param("id") long id, @Param("change") Stock change);
}
