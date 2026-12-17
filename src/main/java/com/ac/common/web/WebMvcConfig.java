package com.ac.common.web;

import com.ac.common.security.AuthInterceptor;
import com.ac.log.web.OperLogInterceptor;
import com.ac.open.security.OpenAuthInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.ArrayList;
import java.util.List;

/**
 * Web 配置：
 * 1) 鉴权拦截器只挂 /api/**，并放行登录、探活与错误页；
 * 2) H2 控制台排除项只在 dev 生效（FIND-1）：由配置项 app.h2-console.allow 控制，
 *    application.yml 默认 false，application-dev.yml 才置 true；生产包即使误传参数也由
 *    spring.h2.console.enabled=false 兜底，控制台本身不存在；
 * 3) 静态资源（classpath:/static/、file:./web/）不经过拦截器，前端可直接加载；
 * 4) 同源部署，仅放开本地联调需要的跨域。
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    private final AuthInterceptor authInterceptor;
    private final OpenAuthInterceptor openAuthInterceptor;
    private final OperLogInterceptor operLogInterceptor;
    private final boolean allowH2Console;

    public WebMvcConfig(AuthInterceptor authInterceptor, OpenAuthInterceptor openAuthInterceptor,
                        OperLogInterceptor operLogInterceptor,
                        @Value("${app.h2-console.allow:false}") boolean allowH2Console) {
        this.authInterceptor = authInterceptor;
        this.openAuthInterceptor = openAuthInterceptor;
        this.operLogInterceptor = operLogInterceptor;
        this.allowH2Console = allowH2Console;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        List<String> excludes = new ArrayList<String>();
        excludes.add("/api/v1/auth/login");
        excludes.add("/api/v1/ping");
        excludes.add("/error");
        if (allowH2Console) {
            // 仅 dev：H2 控制台自带页面与登录表单，不经过 /api 鉴权
            excludes.add("/h2-console/**");
        }
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/api/**")
                .excludePathPatterns(excludes);
        // 操作日志（P1，FR-SYS-05）：只记写操作（GET/OPTIONS/HEAD 不记），注册在鉴权之后，
        // 因此 preHandle/afterCompletion 能拿到 UserContext（登录接口被鉴权放行，操作人为空）；
        // afterCompletion 先于 AuthInterceptor.afterCompletion 执行（逆序），此时用户上下文尚未清理。
        registry.addInterceptor(operLogInterceptor)
                .addPathPatterns("/api/**");
        // 开放接口独立签名鉴权（只挂 /open/**）：不依赖登录令牌、不做 @RequirePerm。
        // 注意未排除 /open/v1/ping：该接口响应要回显 appKey，必须先通过签名校验才知道是哪个应用。
        registry.addInterceptor(openAuthInterceptor)
                .addPathPatterns("/open/**");
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOriginPatterns("*")
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .exposedHeaders(TraceIdContext.HEADER)
                .maxAge(3600);
    }
}
