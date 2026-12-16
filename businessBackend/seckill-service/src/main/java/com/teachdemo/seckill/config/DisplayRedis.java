package com.teachdemo.seckill.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class DisplayRedis {
    @Bean(destroyMethod="shutdown")
    RedissonClient redis(@Value("${seckill.display.redis-url}") String address,
                         @Value("${seckill.display.redis-password}") String password) {
        var config = new Config();
        config.setLazyInitialization(true);
        config.setCodec(StringCodec.INSTANCE);
        config.setThreads(3).setNettyThreads(3);
        var server = config.useSingleServer().setAddress(address).setConnectTimeout(700).setTimeout(900)
            .setRetryAttempts(0).setConnectionMinimumIdleSize(1).setConnectionPoolSize(16)
            .setSubscriptionConnectionMinimumIdleSize(1);
        if (!password.isBlank()) server.setPassword(password);
        return Redisson.create(config);
    }
}
