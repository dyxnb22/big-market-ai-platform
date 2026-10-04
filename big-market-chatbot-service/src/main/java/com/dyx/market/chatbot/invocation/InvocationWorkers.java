package com.dyx.market.chatbot.invocation;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Configuration
@ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
public class InvocationWorkers {
    @Bean(name="aiInvocationWorkers",destroyMethod="shutdown")
    ThreadPoolExecutor workers(){return new ThreadPoolExecutor(8,8,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(16),
        task->{Thread t=new Thread(task,"ai-invocation");t.setDaemon(true);return t;},new ThreadPoolExecutor.AbortPolicy());}
    @Bean(name="aiSseReaders",destroyMethod="shutdown")
    ThreadPoolExecutor readers(){return new ThreadPoolExecutor(8,8,0,TimeUnit.SECONDS,new java.util.concurrent.SynchronousQueue<>(),
        task->{Thread t=new Thread(task,"ai-sse-reader");t.setDaemon(true);return t;},new ThreadPoolExecutor.AbortPolicy());}
}
