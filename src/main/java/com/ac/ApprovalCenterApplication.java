package com.ac;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 审批中心启动类。
 * @EnableScheduling：超时扫描（flow/timeout/TimeoutScanner）用 Spring 自带 @Scheduled，不引入调度框架。
 */
@SpringBootApplication
@EnableScheduling
public class ApprovalCenterApplication {

    public static void main(String[] args) {
        SpringApplication.run(ApprovalCenterApplication.class, args);
    }
}
