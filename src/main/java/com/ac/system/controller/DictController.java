package com.ac.system.controller;

import com.ac.common.security.RequirePerm;
import com.ac.common.web.Result;
import com.ac.system.dto.DictItemVO;
import com.ac.system.dto.DictSaveReq;
import com.ac.system.dto.DictTypeVO;
import com.ac.system.dto.IdResp;
import com.ac.system.service.DictService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 字典接口（PLAN 3.3 第 14 号 + 字典管理）：
 * - GET /dicts/{dictType}：已登录即可访问（发起页 / 详情页 / 模板页取选项），默认只返回启用项；
 * - GET /dicts/types：字典类型汇总，需 system:dict:list；
 * - POST / PUT / DELETE：字典维护，需 system:dict:edit。
 */
@RestController
@RequestMapping("/api/v1/dicts")
public class DictController {

    private final DictService dictService;

    public DictController(DictService dictService) {
        this.dictService = dictService;
    }

    /**
     * 按类型取字典项（登录即可读）：默认只返回启用项，保持既有契约；
     * all=true 返回该类型下全部未删除项（含停用，供字典管理页回显）；status=0/1 按状态过滤。
     */
    @GetMapping("/{dictType}")
    public Result<List<DictItemVO>> listByType(@PathVariable("dictType") String dictType,
                                               @RequestParam(value = "status", required = false) Integer status,
                                               @RequestParam(value = "all", required = false) Boolean all) {
        return Result.ok(dictService.listByType(dictType, status, all));
    }

    /**
     * 字典类型汇总：权限 system:dict:list。返回 [{dictType, count}]，仅统计未删除的字典项。
     * 注意：字面量路径 /types 优先于 /{dictType} 模板匹配，不会与按类型查询冲突。
     */
    @GetMapping("/types")
    @RequirePerm("system:dict:list")
    public Result<List<DictTypeVO>> types() {
        return Result.ok(dictService.listTypes());
    }

    /**
     * 新增字典项：权限 system:dict:edit。返回 data:{id（字符串）}。
     */
    @PostMapping
    @RequirePerm("system:dict:edit")
    public Result<IdResp> create(@RequestBody DictSaveReq req) {
        return Result.ok(new IdResp(dictService.create(req)));
    }

    /**
     * 修改字典项：权限 system:dict:edit。dictType / dictCode 不可修改（请求体即使带上也忽略）；
     * 部分更新语义，成功 data=null。
     */
    @PutMapping("/{id}")
    @RequirePerm("system:dict:edit")
    public Result<Void> update(@PathVariable("id") Long id, @RequestBody DictSaveReq req) {
        dictService.update(id, req);
        return Result.ok();
    }

    /**
     * 删除字典项：权限 system:dict:edit。逻辑删除，成功 data=null。
     */
    @DeleteMapping("/{id}")
    @RequirePerm("system:dict:edit")
    public Result<Void> delete(@PathVariable("id") Long id) {
        dictService.delete(id);
        return Result.ok();
    }
}
