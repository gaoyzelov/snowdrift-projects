package com.snowdrift.framework.web.config;

import com.alibaba.ttl.TtlRunnable;
import com.snowdrift.framework.base.exception.BizException;
import com.snowdrift.framework.base.result.ResultCode;
import com.snowdrift.framework.base.util.AssertUtil;
import com.snowdrift.framework.web.properties.AsyncProperties;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.Map;
import java.util.concurrent.Executor;

/**
 * SnowdriftExecutorConfiguration
 *
 * @author gaoyzelov
 * @date 2024/8/19 11:24
 * @description 异步线程池配置类
 * @since 1.0.0
 */
@Slf4j
@AutoConfiguration
@EnableConfigurationProperties(AsyncProperties.class)
@ConditionalOnProperty(prefix = "snowdrift.async", name = "enabled", havingValue = "true")
public class SnowdriftExecutorConfiguration {

    private final AsyncProperties properties;

    public SnowdriftExecutorConfiguration(AsyncProperties properties) {
        this.properties = properties;
    }

    @Bean(name = "snowdriftAsyncExecutor")
    public Executor getAsyncExecutor() {
        AssertUtil.predicate(() -> properties.getCorePoolSize() <= properties.getMaxPoolSize(),
                "corePoolSize 不能大于 maxPoolSize");
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(properties.getCorePoolSize());
        executor.setMaxPoolSize(properties.getMaxPoolSize());
        executor.setQueueCapacity(properties.getQueueCapacity());
        executor.setThreadNamePrefix(properties.getThreadNamePrefix());
        executor.setTaskDecorator(SnowdriftExecutorConfiguration::propagateContext);
        executor.setWaitForTasksToCompleteOnShutdown(properties.getWaitForTasksToCompleteOnShutdown());
        executor.setAwaitTerminationSeconds(properties.getAwaitTerminationSeconds());
        executor.setRejectedExecutionHandler((r, e) -> {
            log.error("线程池已满，任务提交失败");
            throw new BizException(ResultCode.TOO_MANY_REQUESTS);
        });
        executor.initialize();
        return executor;
    }

    // TTL 传播请求与安全上下文，MDC 需单独快照并在任务结束后恢复工作线程原值。
    static Runnable propagateContext(Runnable task) {
        Map<String, String> callerMdc = MDC.getCopyOfContextMap();
        Runnable ttlTask = TtlRunnable.get(task);
        Runnable delegate = ttlTask != null ? ttlTask : task;
        return () -> {
            Map<String, String> workerMdc = MDC.getCopyOfContextMap();
            applyMdc(callerMdc);
            try {
                delegate.run();
            } finally {
                applyMdc(workerMdc);
            }
        };
    }

    private static void applyMdc(Map<String, String> context) {
        if (context == null) {
            MDC.clear();
        } else {
            MDC.setContextMap(context);
        }
    }
}
