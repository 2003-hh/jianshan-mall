package com.teachdemo.trade.shipment;

import org.apache.ibatis.annotations.Mapper;
import com.teachdemo.trade.shipment.ShipmentData.Stage;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ShipmentRepository {
    ShipmentRow byOrder(@Param("orderId") long orderId);
    ShipmentRow lockByOrder(@Param("orderId") long orderId);
    List<ShipmentRow.Event> events(@Param("id") long id);
    List<ShipmentRow.Due> due();
    List<String> dueReceipts();
    LocalDateTime now();
    void insert(@Param("orderId") long orderId, @Param("trackingNo") String trackingNo,
                @Param("carrierCode") String carrierCode, @Param("now") LocalDateTime now,
                @Param("next") LocalDateTime next);
    void insertEvent(@Param("id") long id, @Param("stage") Stage stage, @Param("step") int step,
                     @Param("description") String description, @Param("source") String source,
                     @Param("now") LocalDateTime now);
    int move(@Param("id") long id, @Param("version") long version, @Param("stage") Stage stage,
             @Param("automatic") boolean automatic, @Param("now") LocalDateTime now,
             @Param("next") LocalDateTime next);
    int simulation(@Param("id") long id, @Param("version") long version, @Param("enabled") boolean enabled,
                   @Param("now") LocalDateTime now, @Param("next") LocalDateTime next);
    int shipOrder(@Param("id") long id, @Param("trackingNo") String trackingNo, @Param("now") LocalDateTime now);
    int signOrder(@Param("id") long id, @Param("now") LocalDateTime now, @Param("due") LocalDateTime due);
    int confirmReceipt(@Param("id") long id, @Param("source") String source, @Param("now") LocalDateTime now);
}
