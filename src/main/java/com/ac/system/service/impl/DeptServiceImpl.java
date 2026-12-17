package com.ac.system.service.impl;

import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;
import com.ac.system.dto.DeptOptionVO;
import com.ac.system.dto.DeptSaveReq;
import com.ac.system.dto.DeptTreeVO;
import com.ac.system.entity.SysDept;
import com.ac.system.entity.SysUser;
import com.ac.system.mapper.SysDeptMapper;
import com.ac.system.mapper.SysUserMapper;
import com.ac.system.service.DeptService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 部门树与部门维护（PLAN 3.3 第 11 号）：
 * 1) tree：status 为空时只返回启用部门，返回 leaderName、children 嵌套与 remark（前端编辑回显）；
 * 2) options：登录即可读的扁平部门列表；
 * 3) create / update / delete：组织架构维护，删除为逻辑删除并做子部门、在职用户两道拦截。
 */
@Service
public class DeptServiceImpl implements DeptService {

    private static final Logger log = LoggerFactory.getLogger(DeptServiceImpl.class);

    /** 根部门：parent_id = 0。 */
    private static final long ROOT_PARENT_ID = 0L;

    /** 与 db schema 的列长度一致，超长在业务层就返回 40001，不让数据库抛 50000。 */
    private static final int MAX_CODE_LENGTH = 50;
    private static final int MAX_NAME_LENGTH = 100;
    private static final int MAX_REMARK_LENGTH = 500;

    /** 成环检测向上回溯的最大层数（防御脏数据造成的死循环，正常组织架构远小于该值）。 */
    private static final int MAX_DEPT_DEPTH = 64;

    private final SysDeptMapper sysDeptMapper;
    private final SysUserMapper sysUserMapper;

    public DeptServiceImpl(SysDeptMapper sysDeptMapper, SysUserMapper sysUserMapper) {
        this.sysDeptMapper = sysDeptMapper;
        this.sysUserMapper = sysUserMapper;
    }

    @Override
    public List<DeptTreeVO> tree(Integer status) {
        QueryWrapper<SysDept> wrapper = new QueryWrapper<SysDept>();
        wrapper.eq("status", status == null ? Integer.valueOf(1) : status);
        wrapper.orderByAsc("sort_no").orderByAsc("id");
        List<SysDept> depts = sysDeptMapper.selectList(wrapper);

        Set<Long> leaderIds = new LinkedHashSet<Long>();
        for (SysDept dept : depts) {
            if (dept.getLeaderId() != null) {
                leaderIds.add(dept.getLeaderId());
            }
        }
        Map<Long, String> leaderNames = new LinkedHashMap<Long, String>();
        if (!leaderIds.isEmpty()) {
            List<SysUser> leaders = sysUserMapper.selectBatchIds(leaderIds);
            for (SysUser leader : leaders) {
                leaderNames.put(leader.getId(), leader.getRealName());
            }
        }

        Map<Long, DeptTreeVO> index = new LinkedHashMap<Long, DeptTreeVO>();
        List<DeptTreeVO> roots = new ArrayList<DeptTreeVO>();
        for (SysDept dept : depts) {
            DeptTreeVO vo = new DeptTreeVO();
            vo.setId(dept.getId());
            vo.setParentId(dept.getParentId());
            vo.setDeptName(dept.getDeptName());
            vo.setDeptCode(dept.getDeptCode());
            vo.setLeaderId(dept.getLeaderId());
            vo.setLeaderName(leaderNames.get(dept.getLeaderId()));
            vo.setSortNo(dept.getSortNo());
            vo.setStatus(dept.getStatus());
            vo.setRemark(dept.getRemark());
            index.put(dept.getId(), vo);
        }
        for (SysDept dept : depts) {
            DeptTreeVO vo = index.get(dept.getId());
            DeptTreeVO parent = dept.getParentId() == null ? null : index.get(dept.getParentId());
            if (parent == null) {
                roots.add(vo);
            } else {
                parent.getChildren().add(vo);
            }
        }
        return roots;
    }

    /**
     * 部门选择（登录即可读）：status=1；@TableLogic 自动排除 deleted=1；
     * 扁平返回（不拼 children），排序与 tree 一致（sort_no, id 升序）。
     */
    @Override
    public List<DeptOptionVO> options() {
        QueryWrapper<SysDept> wrapper = new QueryWrapper<SysDept>();
        wrapper.eq("status", Integer.valueOf(1));
        wrapper.orderByAsc("sort_no").orderByAsc("id");
        List<SysDept> depts = sysDeptMapper.selectList(wrapper);
        List<DeptOptionVO> list = new ArrayList<DeptOptionVO>(depts.size());
        for (SysDept dept : depts) {
            DeptOptionVO vo = new DeptOptionVO();
            vo.setId(dept.getId());
            vo.setDeptName(dept.getDeptName());
            vo.setParentId(dept.getParentId());
            list.add(vo);
        }
        return list;
    }

    /**
     * 新增部门（POST /api/v1/depts）。
     * 校验：deptName / deptCode 必填；deptCode 全局唯一（含已逻辑删除的行，因为唯一键只约束 dept_code）；
     * parentId 为 0 或必须指向「已存在且启用」的部门（否则 40001）；
     * leaderId 可选，给了必须指向启用用户（否则 40001）；sortNo 默认 0，status 默认 1。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long create(DeptSaveReq req) {
        if (req == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：请求体不能为空");
        }
        String deptName = requireText(req.getDeptName(), "部门名称", MAX_NAME_LENGTH);
        String deptCode = requireText(req.getDeptCode(), "部门编码", MAX_CODE_LENGTH);
        if (sysDeptMapper.countByDeptCodeIncludeDeleted(deptCode) > 0) {
            throw new BizException(ResultCode.CONFLICT, "部门编码已存在：" + deptCode);
        }
        Long parentId = req.getParentId() == null ? Long.valueOf(ROOT_PARENT_ID) : req.getParentId();
        checkParent(parentId, null);
        checkLeader(req.getLeaderId());
        Integer status = req.getStatus() == null ? Integer.valueOf(1) : req.getStatus();
        checkStatus(status);

        SysDept dept = new SysDept();
        dept.setParentId(parentId);
        dept.setDeptCode(deptCode);
        dept.setDeptName(deptName);
        dept.setLeaderId(req.getLeaderId());
        dept.setSortNo(req.getSortNo() == null ? Integer.valueOf(0) : req.getSortNo());
        dept.setStatus(status);
        dept.setRemark(normalizeRemark(req.getRemark()));
        sysDeptMapper.insert(dept);
        log.info("[dept] 新增部门 id={} code={} name={} parentId={}", dept.getId(), deptCode, deptName, parentId);
        return dept.getId();
    }

    /**
     * 修改部门（PUT /api/v1/depts/{id}）：部分更新语义。
     * deptName / deptCode 必填；parentId 不传（或不出现）= 不改；
     * leaderId / sortNo / status / remark 不出现 = 不改，出现且为 null = 清空或恢复默认值；
     * 校验（与新增一致）：deptCode 变更时查唯一、上级部门必须存在且启用、负责人必须启用；
     * 额外校验：不能把自己挂到自己的子孙部门下（成环 → 40001）。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(Long id, DeptSaveReq req) {
        SysDept exist = id == null ? null : sysDeptMapper.selectById(id);
        if (exist == null) {
            throw new BizException(ResultCode.NOT_FOUND, "部门不存在");
        }
        if (req == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：请求体不能为空");
        }
        String deptName = requireText(req.getDeptName(), "部门名称", MAX_NAME_LENGTH);
        String deptCode = requireText(req.getDeptCode(), "部门编码", MAX_CODE_LENGTH);
        if (!deptCode.equals(exist.getDeptCode()) && sysDeptMapper.countByDeptCodeIncludeDeleted(deptCode) > 0) {
            throw new BizException(ResultCode.CONFLICT, "部门编码已存在：" + deptCode);
        }
        Long parentId = req.getParentId() == null ? exist.getParentId() : req.getParentId();
        Long normalizedParent = parentId == null ? Long.valueOf(ROOT_PARENT_ID) : parentId;
        checkParent(normalizedParent, id);
        if (req.isLeaderIdPresent()) {
            checkLeader(req.getLeaderId());
        }

        SysDept update = new SysDept();
        update.setId(id);
        update.setDeptName(deptName);
        update.setDeptCode(deptCode);
        update.setParentId(normalizedParent);
        if (req.isSortNoPresent()) {
            update.setSortNo(req.getSortNo() == null ? Integer.valueOf(0) : req.getSortNo());
        }
        if (req.isStatusPresent()) {
            Integer status = req.getStatus() == null ? Integer.valueOf(1) : req.getStatus();
            checkStatus(status);
            update.setStatus(status);
        }
        // leaderId 必填性校验放在 isLeaderIdPresent 分支里：不出现表示不改，出现且非空表示换负责人
        if (req.isLeaderIdPresent() && req.getLeaderId() != null) {
            update.setLeaderId(req.getLeaderId());
        }
        String remark = normalizeRemark(req.getRemark());
        if (req.isRemarkPresent() && remark != null) {
            update.setRemark(remark);
        }

        // 需要「显式置空」的字段（leaderId / remark）走 UpdateWrapper：MyBatis-Plus 默认忽略实体里的 null 字段
        UpdateWrapper<SysDept> clearWrapper = new UpdateWrapper<SysDept>();
        clearWrapper.eq("id", id);
        boolean needClear = false;
        if (req.isLeaderIdPresent() && req.getLeaderId() == null) {
            clearWrapper.set("leader_id", null);
            needClear = true;
        }
        if (req.isRemarkPresent() && remark == null) {
            clearWrapper.set("remark", null);
            needClear = true;
        }
        if (needClear) {
            sysDeptMapper.update(update, clearWrapper);
        } else {
            sysDeptMapper.updateById(update);
        }
        log.info("[dept] 修改部门 id={} code={} name={} parentId={}", id, deptCode, deptName, normalizedParent);
    }

    /**
     * 删除部门（DELETE /api/v1/depts/{id}）：逻辑删除（@TableLogic）。
     * 有子部门或有未删除的在职用户（status=1）时拒绝并说明原因（40900）。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        SysDept exist = id == null ? null : sysDeptMapper.selectById(id);
        if (exist == null) {
            throw new BizException(ResultCode.NOT_FOUND, "部门不存在");
        }
        QueryWrapper<SysDept> childrenWrapper = new QueryWrapper<SysDept>();
        childrenWrapper.eq("parent_id", id);
        Long children = sysDeptMapper.selectCount(childrenWrapper);
        if (children != null && children.longValue() > 0L) {
            throw new BizException(ResultCode.CONFLICT,
                    "该部门下仍有 " + children.longValue() + " 个子部门，不能删除");
        }
        QueryWrapper<SysUser> usersWrapper = new QueryWrapper<SysUser>();
        usersWrapper.eq("dept_id", id).eq("status", Integer.valueOf(1));
        Long users = sysUserMapper.selectCount(usersWrapper);
        if (users != null && users.longValue() > 0L) {
            throw new BizException(ResultCode.CONFLICT,
                    "该部门下仍有 " + users.longValue() + " 名在职用户，不能删除");
        }
        sysDeptMapper.deleteById(id);
        log.info("[dept] 逻辑删除部门 id={} code={} name={}", id, exist.getDeptCode(), exist.getDeptName());
    }

    // ==================== 校验辅助 ====================

    /**
     * 上级部门校验：0 为根；否则必须存在、未被逻辑删除、且处于启用状态。
     * 传入 selfId（修改场景）时额外做成环检测：从新上级向上回溯，遇到自己说明挂到了自己的子孙下。
     */
    private void checkParent(Long parentId, Long selfId) {
        Long normalized = parentId == null ? Long.valueOf(ROOT_PARENT_ID) : parentId;
        if (normalized.longValue() == ROOT_PARENT_ID) {
            return;
        }
        if (selfId != null && normalized.equals(selfId)) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：上级部门不能是自己");
        }
        SysDept parent = sysDeptMapper.selectById(normalized);
        if (parent == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：上级部门不存在或已删除：" + normalized);
        }
        if (parent.getStatus() == null || parent.getStatus().intValue() != 1) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：上级部门已停用：" + parent.getDeptName());
        }
        if (selfId == null) {
            return;
        }
        Long cursor = parent.getId();
        int depth = 0;
        while (cursor != null && cursor.longValue() != ROOT_PARENT_ID && depth++ < MAX_DEPT_DEPTH) {
            if (cursor.equals(selfId)) {
                throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：不能把部门挂到自己的子孙部门下");
            }
            SysDept node = sysDeptMapper.selectById(cursor);
            cursor = node == null ? Long.valueOf(ROOT_PARENT_ID) : node.getParentId();
        }
    }

    /** 负责人校验：可选；给了必须指向未删除且启用（status=1）的用户。 */
    private void checkLeader(Long leaderId) {
        if (leaderId == null) {
            return;
        }
        SysUser leader = sysUserMapper.selectById(leaderId);
        if (leader == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：负责人不存在或已删除：" + leaderId);
        }
        if (leader.getStatus() == null || leader.getStatus().intValue() != 1) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：负责人已停用：" + leader.getRealName());
        }
    }

    /** status 只允许 1 正常 / 0 停用。 */
    private void checkStatus(Integer status) {
        if (status == null || (status.intValue() != 0 && status.intValue() != 1)) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：status 只能为 0 或 1");
        }
    }

    private String requireText(String value, String label, int maxLength) {
        if (value == null || value.trim().isEmpty()) {
            throw new BizException(ResultCode.PARAM_INVALID, "参数校验失败：" + label + "不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new BizException(ResultCode.PARAM_INVALID,
                    "参数校验失败：" + label + "长度不能超过 " + maxLength + " 个字符");
        }
        return trimmed;
    }

    /** 备注：空白归一为 null（列可空），超长 40001。 */
    private String normalizeRemark(String remark) {
        if (remark == null) {
            return null;
        }
        String trimmed = remark.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_REMARK_LENGTH) {
            throw new BizException(ResultCode.PARAM_INVALID,
                    "参数校验失败：备注长度不能超过 " + MAX_REMARK_LENGTH + " 个字符");
        }
        return trimmed;
    }
}
