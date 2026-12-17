package com.ac.flow.callback;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 自定义回调节点专用线程池：HTTP 请求在独立线程执行，绝不占用审批主事务线程；
 * 队列满时提交方捕获 RejectedExecutionException，记录保留待扫描器重试，不影响主流程。
 */
@Configuration
public class FlowCallbackExecutorConfig {

    @Bean(name = "flowCallbackExecutor", destroyMethod = "shutdown")
    public ThreadPoolTaskExecutor flowCallbackExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(500);
        executor.setThreadNamePrefix("flow-callback-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(5);
        return executor;
    }
}
