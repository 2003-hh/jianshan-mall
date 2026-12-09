package com.teachdemo.product.repository;

import com.teachdemo.product.dto.StockData.*;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface OrderStockRepository {
    void ensureAnchor(@Param("orderNo") String orderNo, @Param("digest") String digest);
    Operation lock(@Param("orderNo") String orderNo);
    Operation find(@Param("orderNo") String orderNo);
    void insertLines(@Param("orderNo") String orderNo, @Param("digest") String digest,
                     @Param("lines") List<Line> lines, @Param("status") String status);
    void finish(@Param("orderNo") String orderNo, @Param("status") String status, @Param("failure") String failure);
    int changeStock(@Param("id") long id, @Param("delta") int delta);
}
