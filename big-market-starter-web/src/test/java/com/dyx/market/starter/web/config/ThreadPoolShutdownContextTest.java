package com.dyx.market.starter.web.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

public class ThreadPoolShutdownContextTest {
    @Configuration
    static class TwoWorkers {
        @Bean ThreadPoolExecutor invocationWorker() { return pool(); }
        @Bean ThreadPoolExecutor streamReader() { return pool(); }
        private ThreadPoolExecutor pool() { return new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>()); }
    }

    @Test
    public void multipleWorkerPoolsBootAndAllCloseAfterAcceptedTasksFinish() {
        AtomicReference<ThreadPoolExecutor> invocation = new AtomicReference<>(), stream = new AtomicReference<>();
        new ApplicationContextRunner().withUserConfiguration(TwoWorkers.class)
                .withConfiguration(AutoConfigurations.of(ThreadPoolShutdownAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    invocation.set(context.getBean("invocationWorker", ThreadPoolExecutor.class));
                    stream.set(context.getBean("streamReader", ThreadPoolExecutor.class));
                    assertThat(invocation.get().submit(() -> "confirmed answer").get(2, TimeUnit.SECONDS)).isEqualTo("confirmed answer");
                    assertThat(stream.get().submit(() -> "stored chunk").get(2, TimeUnit.SECONDS)).isEqualTo("stored chunk");
                });
        assertThat(invocation.get().isTerminated()).isTrue();
        assertThat(stream.get().isTerminated()).isTrue();
    }
}
