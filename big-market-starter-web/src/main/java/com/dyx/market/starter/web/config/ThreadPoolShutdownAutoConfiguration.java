package com.dyx.market.starter.web.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.List;

/**
 * 线程池优雅关闭自动配置，应用退出时等待任务完成后关闭 {@link ThreadPoolExecutor}。
 */
@Slf4j
@Configuration
@ConditionalOnBean(ThreadPoolExecutor.class)
public class ThreadPoolShutdownAutoConfiguration {

    @Bean
    public DisposableBean threadPoolExecutorShutdownHook(List<ThreadPoolExecutor> threadPools) {
        return () -> {
            threadPools.forEach(ThreadPoolExecutor::shutdown);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            try {
                for (ThreadPoolExecutor pool : threadPools) {
                    if (!pool.awaitTermination(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) {
                        pool.shutdownNow();
                    }
                }
            } catch (InterruptedException e) {
                threadPools.forEach(ThreadPoolExecutor::shutdownNow);
                Thread.currentThread().interrupt();
            }
            log.info("{} ThreadPoolExecutor pools shut down gracefully", threadPools.size());
        };
    }
}
