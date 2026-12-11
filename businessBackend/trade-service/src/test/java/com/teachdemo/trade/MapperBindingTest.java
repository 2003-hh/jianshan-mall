package com.teachdemo.trade;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.teachdemo.trade.aftersale.AfterSaleRepository;
import com.teachdemo.trade.cart.CartRepository;
import com.teachdemo.trade.order.OrderRepository;
import com.teachdemo.trade.payment.PaymentRepository;
import com.teachdemo.trade.refund.RefundRepository;
import com.teachdemo.trade.shipment.ShipmentRepository;
import com.teachdemo.trade.support.SupportRepository;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

class MapperBindingTest {
    @Test
    void eachBusinessMapperResolvesItsSqlStatements() throws Exception {
        var configuration = new Configuration();
        var resources = new PathMatchingResourcePatternResolver().getResources("classpath:/mapper/*/*.xml");
        for (var resource : resources) {
            try (var input = resource.getInputStream()) {
                new XMLMapperBuilder(input, configuration, resource.getDescription(),
                    configuration.getSqlFragments()).parse();
            }
        }
        for (var mapper : List.of(CartRepository.class, OrderRepository.class, PaymentRepository.class,
                ShipmentRepository.class, AfterSaleRepository.class, RefundRepository.class, SupportRepository.class)) {
            assertTrue(mapper.isAnnotationPresent(Mapper.class), mapper.getName());
            for (var method : mapper.getDeclaredMethods()) {
                String statement = mapper.getName() + "." + method.getName();
                assertTrue(configuration.hasStatement(statement), statement);
            }
        }
    }
}
