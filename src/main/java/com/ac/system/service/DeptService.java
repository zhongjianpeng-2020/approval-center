package com.ac.system.service;

import com.ac.system.dto.DeptOptionVO;
import com.ac.system.dto.DeptSaveReq;
import com.ac.system.dto.DeptTreeVO;

import java.util.List;

/**
 * 部门服务（PLAN 3.3 第 11 号）：组织架构查询与维护。
 */
public interface DeptService {

    /**
     * 部门树；status 为空时只返回 status=1 的部门。返回含 remark（前端编辑回显用）。
     */
    List<DeptTreeVO> tree(Integer status);

    /**
     * 部门选择（发起审批页的「部门」控件用）：登录即可读，不校验 system:dept:list。
     * 返回启用（status=1）且未被逻辑删除的全部部门，扁平列表（前端按 parentId 自行拼层级），
     * 按 sort_no, id 升序。
     */
    List<DeptOptionVO> options();

    /**
     * 新增部门（POST /api/v1/depts），返回新部门 id。
     * deptName / deptCode 必填；deptCode 全局唯一；parentId 为 0 或指向已存在且启用的部门；
     * leaderId 可选且必须指向启用用户；sortNo 默认 0；status 默认 1。
     */
    Long create(DeptSaveReq req);

    /**
     * 修改部门（PUT /api/v1/depts/{id}）：部分更新语义，parentId 不传 = 不改；
     * 不能把自己挂到自己的子孙部门下（成环 → 40001）。
     */
    void update(Long id, DeptSaveReq req);

    /**
     * 逻辑删除部门（DELETE /api/v1/depts/{id}）：
     * 有子部门或有未删除的在职用户（status=1）时拒绝（40900）。
     */
    void delete(Long id);
}
