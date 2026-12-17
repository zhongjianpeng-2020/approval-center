package com.ac.flow.draft.controller;

import com.ac.common.web.PageResult;
import com.ac.common.web.Result;
import com.ac.flow.draft.dto.DraftListVO;
import com.ac.flow.draft.dto.DraftQuery;
import com.ac.flow.draft.dto.DraftSaveReq;
import com.ac.flow.draft.dto.DraftVO;
import com.ac.flow.draft.service.DraftService;
import com.ac.system.dto.IdResp;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 草稿接口（P1 FR-APV-03）：登录即可，只能操作自己的草稿（别人的 40300，不存在 40400）。
 * 1) POST /api/v1/drafts：保存草稿（body.id 有则更新、无则新建）→ data {id}；
 * 2) GET /api/v1/drafts?pageNum=&pageSize=&keyword=：我的草稿分页（不返回 formData）；
 * 3) GET /api/v1/drafts/{id}：草稿详情（formData 反序列化为对象）；
 * 4) DELETE /api/v1/drafts/{id}：逻辑删除本人草稿。
 */
@RestController
@RequestMapping("/api/v1/drafts")
public class DraftController {

    private final DraftService draftService;

    public DraftController(DraftService draftService) {
        this.draftService = draftService;
    }

    @PostMapping
    public Result<IdResp> save(@RequestBody DraftSaveReq req) {
        return Result.ok(new IdResp(draftService.save(req)));
    }

    @GetMapping
    public Result<PageResult<DraftListVO>> page(@ModelAttribute DraftQuery query) {
        return Result.ok(draftService.page(query));
    }

    @GetMapping("/{id}")
    public Result<DraftVO> detail(@PathVariable("id") Long id) {
        return Result.ok(draftService.detail(id));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("id") Long id) {
        draftService.delete(id);
        return Result.ok();
    }
}
