package com.ac.flow.instance.controller;

import com.ac.common.security.RequirePerm;
import com.ac.common.web.PageResult;
import com.ac.common.web.Result;
import com.ac.flow.instance.dto.InstanceAdminQuery;
import com.ac.flow.instance.dto.InstanceAdminVO;
import com.ac.flow.instance.dto.InstanceDetailVO;
import com.ac.flow.instance.dto.InstanceQuery;
import com.ac.flow.instance.dto.InstanceMineVO;
import com.ac.flow.instance.dto.ReturnableNodeVO;
import com.ac.flow.instance.dto.SubmitReq;
import com.ac.flow.instance.dto.SubmitResp;
import com.ac.flow.instance.dto.TerminateReq;
import com.ac.flow.instance.service.InstanceService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 流程实例接口（PLAN 3.3 第 27-32 号）：写接口按权限标识，读接口按登录 + 参与人校验。
 */
@RestController
@RequestMapping("/api/v1/instances")
public class InstanceController {

    private final InstanceService instanceService;

    public InstanceController(InstanceService instanceService) {
        this.instanceService = instanceService;
    }

    @PostMapping
    @RequirePerm("apv:instance:add")
    public Result<SubmitResp> submit(@RequestBody SubmitReq req,
                                     @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        return Result.ok(instanceService.submit(req, idempotencyKey));
    }

    @GetMapping("/mine")
    public Result<PageResult<InstanceMineVO>> mine(@ModelAttribute InstanceQuery query) {
        return Result.ok(instanceService.pageMine(query));
    }

    /**
     * 全量审批查询（P1 FR-RPT-02，管理员/审计视角）：@RequirePerm(system:user:list) + 叠加数据权限。
     * 根路径 GET /api/v1/instances 与 GET /api/v1/instances/{id} 是不同路径模式，不冲突。
     */
    @GetMapping
    @RequirePerm("system:user:list")
    public Result<PageResult<InstanceAdminVO>> pageAll(@ModelAttribute InstanceAdminQuery query) {
        return Result.ok(instanceService.pageAll(query));
    }

    /**
     * 全量审批导出（P1 FR-RPT-02）：字面量路径 /export 优先于 /{id}，与详情接口不冲突；
     * 返回 text/csv; charset=UTF-8（带 BOM）+ Content-Disposition attachment; filename="instances.csv"。
     */
    @GetMapping("/export")
    @RequirePerm("system:user:list")
    public ResponseEntity<byte[]> export(@ModelAttribute InstanceAdminQuery query) {
        byte[] bytes = instanceService.exportCsv(query).getBytes(StandardCharsets.UTF_8);
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, "text/csv; charset=UTF-8");
        headers.set(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"instances.csv\"");
        headers.setContentLength(bytes.length);
        return new ResponseEntity<byte[]>(bytes, headers, HttpStatus.OK);
    }

    @GetMapping("/{id}")
    public Result<InstanceDetailVO> detail(@PathVariable("id") Long id) {
        return Result.ok(instanceService.detail(id));
    }

    @GetMapping("/{id}/returnable-nodes")
    public Result<List<ReturnableNodeVO>> returnableNodes(@PathVariable("id") Long id) {
        return Result.ok(instanceService.returnableNodes(id));
    }

    @PostMapping("/{id}/withdraw")
    @RequirePerm("apv:instance:withdraw")
    public Result<Void> withdraw(@PathVariable("id") Long id) {
        instanceService.withdraw(id);
        return Result.ok();
    }

    @PostMapping("/{id}/terminate")
    @RequirePerm("apv:instance:terminate")
    public Result<Void> terminate(@PathVariable("id") Long id,
                                  @RequestBody(required = false) TerminateReq req) {
        instanceService.terminate(id, req == null ? null : req.getReason());
        return Result.ok();
    }

    /**
     * 催办（P1，FR-APV-09 前半）：登录即可，仅「发起人本人」或管理员（perms 含 *）可催办，否则 40300；
     * 实例必须 status=1（否则 40001）；同一实例 4 小时内只能催办一次
     * （sys_config key=task.urge.interval.minutes，默认 240），超限 → 40001。
     * 动作：给当前所有 task_status=0 的处理人各发一条 URGE 站内信，并写一条 action=URGE 的 flow_record。
     */
    @PostMapping("/{id}/urge")
    public Result<Void> urge(@PathVariable("id") Long id) {
        instanceService.urge(id);
        return Result.ok();
    }
}
