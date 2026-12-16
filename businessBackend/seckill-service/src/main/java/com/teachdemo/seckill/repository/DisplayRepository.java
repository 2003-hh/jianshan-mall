package com.teachdemo.seckill.repository;

import com.teachdemo.seckill.dto.DisplayData.*;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface DisplayRepository {
    List<Long> page(long offset, int size);
    long count();
    List<Row> rows(@Param("ids") List<Long> ids);
    List<Balance> balances(@Param("ids") List<Long> ids);
    List<Long> upcoming(long cursor, int minutes);
    List<Long> related(long productId);
}
