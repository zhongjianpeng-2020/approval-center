package com.ac.common;

import com.ac.common.security.TokenService;
import com.ac.common.util.JsonUtils;
import com.ac.system.entity.SysUser;
import com.ac.system.mapper.SysUserMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * BE-01 公共层验收用例：
 * 1) ping 返回 {code:0,msg:success,data:pong,traceId 非空} 且响应头含 X-Trace-Id；
 * 2) 未捕获异常返回 50000，且 msg 不含堆栈/异常类名；
 * 3) 分页插件生效（total=5、单页 2 条）；
 * 4) 逻辑删除生效（DELETE 后按 deleted=1 过滤查询不到）。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ac_common_test;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@AutoConfigureMockMvc
@Import(CommonLayerTest.BoomConfig.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CommonLayerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SysUserMapper sysUserMapper;

    @Autowired
    private TokenService tokenService;

    @TestConfiguration
    static class BoomConfig {

        @Bean
        public BoomController boomController() {
            return new BoomController();
        }
    }

    @RestController
    static class BoomController {

        @GetMapping("/api/v1/test/boom")
        public String boom() {
            throw new IllegalStateException("boom-stack-must-not-leak");
        }
    }

    @Test
    void pingReturnsCodeZeroWithTraceId() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/ping")).andReturn();
        String traceIdHeader = result.getResponse().getHeader("X-Trace-Id");
        assertNotNull(traceIdHeader, "响应头必须包含 X-Trace-Id");
        assertTrue(traceIdHeader.length() > 0);
        Map<String, Object> body = JsonUtils.parseMap(result.getResponse().getContentAsString());
        assertEquals(0, ((Number) body.get("code")).intValue());
        assertEquals("success", body.get("msg"));
        assertEquals("pong", body.get("data"));
        assertEquals(traceIdHeader, body.get("traceId"));
    }

    @Test
    void uncaughtExceptionReturns50000WithoutStack() throws Exception {
        // 鉴权拦截器接管 /api/** 后，控制器用例必须先带令牌，否则拿到的是 40100 而不是 50000
        String token = "Bearer " + tokenService.issue(Long.valueOf(1001L), "admin");
        MvcResult result = mockMvc.perform(get("/api/v1/test/boom").header("Authorization", token)).andReturn();
        Map<String, Object> body = JsonUtils.parseMap(result.getResponse().getContentAsString());
        assertEquals(50000, ((Number) body.get("code")).intValue());
        String msg = String.valueOf(body.get("msg"));
        assertEquals("系统内部错误", msg);
        assertTrue(!msg.contains("boom") && !msg.contains("Exception") && !msg.contains("at com.ac"));
    }

    @Test
    @Order(1)
    void paginationPluginWorks() {
        Page<SysUser> firstPage = sysUserMapper.selectPage(new Page<SysUser>(1, 2), null);
        assertEquals(5L, firstPage.getTotal(), "分页 total 应为演示数据 5 条");
        assertEquals(2, firstPage.getRecords().size(), "pageSize=2 时应返回 2 条");
        assertEquals(3L, firstPage.getPages());
        Page<SysUser> thirdPage = sysUserMapper.selectPage(new Page<SysUser>(3, 2), null);
        assertEquals(1, thirdPage.getRecords().size());
    }

    @Test
    @Order(2)
    void logicDeleteFiltersRows() {
        List<SysUser> before = sysUserMapper.selectList(null);
        assertEquals(5, before.size());
        sysUserMapper.deleteById(1005L);
        assertNull(sysUserMapper.selectById(1005L), "逻辑删除后不应再查到该行");
        assertEquals(4, sysUserMapper.selectList(null).size());
    }
}
