package com.snowdrift.framework.web.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.annotation.EnableAsync;

import java.util.concurrent.Executor;

/**
 * SnowdriftAsyncConfiguration
 *
 * @author gaoyzelov
 * @date 2024/8/19 11:24
 * @description 异步配置类
 * @since 1.0.0
 */
@Slf4j
@EnableAsync
@AutoConfiguration(after = SnowdriftExecutorConfiguration.class)
@ConditionalOnProperty(prefix = "snowdrift.async", name = "enabled", havingValue = "true")
public class SnowdriftAsyncConfiguration {

    private final Executor executor;

    public SnowdriftAsyncConfiguration(@Qualifier("snowdriftAsyncExecutor") Executor executor) {
        this.executor = executor;
    }

    // Spring 只允许一个 AsyncConfigurer，宿主自定义时必须退避。
    @Bean
    @ConditionalOnMissingBean(AsyncConfigurer.class)
    public AsyncConfigurer snowdriftAsyncConfigurer() {
        return new AsyncConfigurer() {

            @Override
            public Executor getAsyncExecutor() {
                return executor;
            }

            @Override
            public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
                return (ex, method, params) -> log.error("异步方法 {} 执行失败", method.getName(), ex);
            }
        };
    }
}
