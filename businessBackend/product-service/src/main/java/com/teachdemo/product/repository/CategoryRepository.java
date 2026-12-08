package com.teachdemo.product.repository;

import com.teachdemo.product.dto.CategoryData.Item;
import com.teachdemo.product.dto.CategoryData.Selection;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface CategoryRepository {
    List<Item> list(@Param("keyword") String keyword, @Param("size") int size, @Param("offset") long offset);
    long count(@Param("keyword") String keyword);
    Item find(@Param("id") long id);
    Item findByName(@Param("name") String name);
    Selection shareById(@Param("id") long id);
    Selection shareByName(@Param("name") String name);
    Item lock(@Param("id") long id);
    void insert(@Param("name") String name);
    int rename(@Param("id") long id, @Param("name") String name, @Param("version") long version);
    void syncProductNames(@Param("id") long id, @Param("name") String name, @Param("oldName") String oldName);
    int delete(@Param("id") long id, @Param("version") long version);
}
