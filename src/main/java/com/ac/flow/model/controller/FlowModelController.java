package com.ac.flow.model.controller;

import com.ac.common.security.RequirePerm;
import com.ac.common.web.PageResult;
import com.ac.common.web.Result;
import com.ac.flow.model.dto.FlowFormSchemaVO;
import com.ac.flow.model.dto.FlowModelSaveReq;
import com.ac.flow.model.dto.FlowModelVO;
import com.ac.flow.model.dto.FlowQuery;
import com.ac.flow.model.dto.FlowStartableVO;
import com.ac.flow.model.dto.FlowVersionCompareVO;
import com.ac.flow.model.dto.FlowVersionDetailVO;
import com.ac.flow.model.dto.FlowVersionItemVO;
import com.ac.flow.model.service.FlowModelService;
import com.ac.system.dto.IdResp;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 流程模型接口（PLAN 3.3 第 20-26 号）。/startable 只要求登录，其余按权限标识。
 */
@RestController
@RequestMapping("/api/v1/flows")
public class FlowModelController {

    private final FlowModelService flowModelService;

    public FlowModelController(FlowModelService flowModelService) {
        this.flowModelService = flowModelService;
    }

    @GetMapping
    @RequirePerm("flow:model:list")
    public Result<PageResult<FlowModelVO>> page(@ModelAttribute FlowQuery query) {
        return Result.ok(flowModelService.page(query));
    }

    @GetMapping("/startable")
    public Result<List<FlowStartableVO>> startable() {
        return Result.ok(flowModelService.listStartable());
    }

    /**
     * 发起页取表单 schema：只要登录（不带 @RequirePerm），不暴露表单列表与表单管理能力。
     * 返回 {flowCode, flowName, formCode, formName, formSchema}，formSchema 为已发布表单 schemaJson 原文。
     */
    @GetMapping("/{flowCode}/form-schema")
    public Result<FlowFormSchemaVO> formSchema(@PathVariable("flowCode") String flowCode) {
        return Result.ok(flowModelService.formSchema(flowCode));
    }

    @GetMapping("/{id}")
    @RequirePerm("flow:model:list")
    public Result<FlowModelVO> detail(@PathVariable("id") Long id) {
        return Result.ok(flowModelService.detail(id));
    }

    @PostMapping
    @RequirePerm("flow:model:add")
    public Result<IdResp> create(@RequestBody FlowModelSaveReq req) {
        return Result.ok(new IdResp(flowModelService.create(req)));
    }

    @PutMapping("/{id}")
    @RequirePerm("flow:model:edit")
    public Result<Void> update(@PathVariable("id") Long id, @RequestBody FlowModelSaveReq req) {
        flowModelService.update(id, req);
        return Result.ok();
    }

    @PostMapping("/{id}/publish")
    @RequirePerm("flow:model:publish")
    public Result<Void> publish(@PathVariable("id") Long id) {
        flowModelService.publish(id);
        return Result.ok();
    }

    @PostMapping("/{id}/disable")
    @RequirePerm("flow:model:publish")
    public Result<Void> disable(@PathVariable("id") Long id) {
        flowModelService.disable(id);
        return Result.ok();
    }

    /** 版本列表：按 versionNo 倒序，current=true 当 versionNo == flow_model.version_no。 */
    @GetMapping("/{id}/versions")
    @RequirePerm("flow:model:list")
    public Result<List<FlowVersionItemVO>> versions(@PathVariable("id") Long id) {
        return Result.ok(flowModelService.versions(id));
    }

    /** 版本对比：compare 为字面量路径，优先于 /{versionNo} 匹配。 */
    @GetMapping("/{id}/versions/compare")
    @RequirePerm("flow:model:list")
    public Result<FlowVersionCompareVO> compareVersions(@PathVariable("id") Long id,
                                                        @RequestParam("from") Integer from,
                                                        @RequestParam("to") Integer to) {
        return Result.ok(flowModelService.compareVersions(id, from, to));
    }

    @GetMapping("/{id}/versions/{versionNo}")
    @RequirePerm("flow:model:list")
    public Result<FlowVersionDetailVO> versionDetail(@PathVariable("id") Long id,
                                                     @PathVariable("versionNo") Integer versionNo) {
        return Result.ok(flowModelService.versionDetail(id, versionNo));
    }

    /** 回滚：覆盖当前流程模型为指定版本快照，status=0（草稿），version_no 不变。 */
    @PostMapping("/{id}/versions/{versionNo}/rollback")
    @RequirePerm("flow:model:publish")
    public Result<Void> rollback(@PathVariable("id") Long id, @PathVariable("versionNo") Integer versionNo) {
        flowModelService.rollback(id, versionNo);
        return Result.ok();
    }
}
