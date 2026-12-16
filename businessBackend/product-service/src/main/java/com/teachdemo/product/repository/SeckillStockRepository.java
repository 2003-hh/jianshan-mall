package com.teachdemo.product.repository;

import com.teachdemo.product.dto.TransferData.*;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface SeckillStockRepository {
    void anchor(String no, Batch batch, String digest);
    Result find(String no);
    Result lock(String no);
    Integer remaining(String no, long id);
    int credit(String no, long id, int quantity);
    int adjust(long id, int delta);
    void recordLines(String no, Batch batch, Result result);
    void finish(Result result);
}
