package com.teachdemo.trade.repository;

import com.teachdemo.trade.entity.CartItem;
import java.util.List;
import org.apache.ibatis.annotations.Param;

public interface CartRepository {
    List<CartItem> list(@Param("user") String user);
    List<CartItem> selected(@Param("user") String user);
    List<CartItem> lockAll(@Param("user") String user);
    CartItem byProduct(@Param("user") String user, @Param("productId") long productId);
    CartItem byId(@Param("user") String user, @Param("id") long id);
    void insert(@Param("user") String user, @Param("productId") long productId, @Param("quantity") int quantity);
    int quantity(@Param("user") String user, @Param("id") long id, @Param("version") long version,
                 @Param("quantity") int quantity);
    int selection(@Param("user") String user, @Param("id") long id, @Param("version") long version,
                  @Param("selected") boolean selected);
    int delete(@Param("user") String user, @Param("id") long id, @Param("version") long version);
}
