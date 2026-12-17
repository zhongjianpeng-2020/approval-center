package com.ac.form.controller;

import com.ac.common.security.RequirePerm;
import com.ac.common.web.PageResult;
import com.ac.common.web.Result;
import com.ac.form.dto.FormQuery;
import com.ac.form.dto.FormSaveReq;
import com.ac.form.dto.FormVO;
import com.ac.form.dto.FormVersionCompareVO;
import com.ac.form.dto.FormVersionDetailVO;
import com.ac.form.dto.FormVersionItemVO;
import com.ac.form.service.FormDefService;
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
 * 表单定义接口（PLAN 3.3 第 15-19 号）。
 */
@RestController
@RequestMapping("/api/v1/forms")
public class FormDefController {

    private final FormDefService formDefService;

    public FormDefController(FormDefService formDefService) {
        this.formDefService = formDefService;
    }

    @GetMapping
    @RequirePerm("form:def:list")
    public Result<PageResult<FormVO>> page(@ModelAttribute FormQuery query) {
        return Result.ok(formDefService.page(query));
    }

    @GetMapping("/{id}")
    @RequirePerm("form:def:list")
    public Result<FormVO> detail(@PathVariable("id") Long id) {
        return Result.ok(formDefService.detail(id));
    }

    @PostMapping
    @RequirePerm("form:def:add")
    public Result<IdResp> create(@RequestBody FormSaveReq req) {
        return Result.ok(new IdResp(formDefService.create(req)));
    }

    @PutMapping("/{id}")
    @RequirePerm("form:def:edit")
    public Result<Void> update(@PathVariable("id") Long id, @RequestBody FormSaveReq req) {
        formDefService.update(id, req);
        return Result.ok();
    }

    @PostMapping("/{id}/publish")
    @RequirePerm("form:def:publish")
    public Result<Void> publish(@PathVariable("id") Long id) {
        formDefService.publish(id);
        return Result.ok();
    }

    /** 版本列表：按 versionNo 倒序，current=true 当 versionNo == form_def.version_no。 */
    @GetMapping("/{id}/versions")
    @RequirePerm("form:def:list")
    public Result<List<FormVersionItemVO>> versions(@PathVariable("id") Long id) {
        return Result.ok(formDefService.versions(id));
    }

    @GetMapping("/{id}/versions/compare")
    @RequirePerm("form:def:list")
    public Result<FormVersionCompareVO> compareVersions(@PathVariable("id") Long id,
                                                       @RequestParam("from") Integer from,
                                                       @RequestParam("to") Integer to) {
        return Result.ok(formDefService.compareVersions(id, from, to));
    }

    @GetMapping("/{id}/versions/{versionNo}")
    @RequirePerm("form:def:list")
    public Result<FormVersionDetailVO> versionDetail(@PathVariable("id") Long id,
                                                    @PathVariable("versionNo") Integer versionNo) {
        return Result.ok(formDefService.versionDetail(id, versionNo));
    }

    /** 回滚：覆盖 form_def 为指定版本快照，status=0（草稿），version_no 不变；权限 form:def:edit。 */
    @PostMapping("/{id}/versions/{versionNo}/rollback")
    @RequirePerm("form:def:edit")
    public Result<Void> rollback(@PathVariable("id") Long id, @PathVariable("versionNo") Integer versionNo) {
        formDefService.rollback(id, versionNo);
        return Result.ok();
    }
}
