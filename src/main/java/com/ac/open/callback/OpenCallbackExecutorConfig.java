package com.ac.open.callback;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 回调推送专用线程池：与 Tomcat 请求线程隔离，队列满时由调度方记录日志并把重试交给扫描器，
 * 绝不向主流程抛异常（拒绝策略在线程池层面不生效，因为提交处已捕获 RejectedExecutionException）。
 */
@Configuration
public class OpenCallbackExecutorConfig {

    @Bean(name = "openCallbackExecutor", destroyMethod = "shutdown")
    public ThreadPoolTaskExecutor openCallbackExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(500);
        executor.setThreadNamePrefix("open-callback-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(5);
        return executor;
    }
}
