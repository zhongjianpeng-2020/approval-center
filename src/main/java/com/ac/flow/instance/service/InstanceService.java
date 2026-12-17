package com.ac.flow.instance.service;

import com.ac.common.web.PageResult;
import com.ac.flow.instance.dto.InstanceAdminQuery;
import com.ac.flow.instance.dto.InstanceAdminVO;
import com.ac.flow.instance.dto.InstanceDetailVO;
import com.ac.flow.instance.dto.InstanceQuery;
import com.ac.flow.instance.dto.InstanceMineVO;
import com.ac.flow.instance.dto.ReturnableNodeVO;
import com.ac.flow.instance.dto.SubmitReq;
import com.ac.flow.instance.dto.SubmitResp;

import java.util.List;

/**
 * 流程实例服务（PLAN 3.3 第 27-32 号）。
 */
public interface InstanceService {

    /** 发起审批：校验发布态与表单必填，生成实例 + 单号 + 首节点任务 + SUBMIT 记录。 */
    SubmitResp submit(SubmitReq req, String idempotencyKey);

    /** 我发起的：投影查询（不含表单/流程快照大字段），每请求只做 1 次 COUNT。 */
    PageResult<InstanceMineVO> pageMine(InstanceQuery query);

    /**
     * 全量审批查询（P1 FR-RPT-02，管理员/审计视角，叠加数据权限）：按 start_time desc, id desc 分页。
     * 非 ALL 数据范围只返回 deptId ∈ 数据范围 或 发起人=本人的实例；管理员（perms 含 *）不受限。
     */
    PageResult<InstanceAdminVO> pageAll(InstanceAdminQuery query);

    /**
     * 全量审批导出（P1 FR-RPT-02）：与 pageAll 相同筛选条件与数据权限，忽略分页，最多 10000 行；
     * 返回带 BOM 的 CSV 文本（列：单号,标题,流程,发起人,部门,状态,当前节点,发起时间,结束时间,耗时秒）。
     */
    String exportCsv(InstanceAdminQuery query);

    /** 详情：参与人校验 + formSchema/formData/records/currentTasks/canApprove/canWithdraw。 */
    InstanceDetailVO detail(Long id);

    /** 可退回节点：仅当前处理人可查。 */
    List<ReturnableNodeVO> returnableNodes(Long id);

    void withdraw(Long id);

    void terminate(Long id, String reason);

    /**
     * 催办（P1，FR-APV-09 前半）：仅发起人或管理员（perms 含 *）；实例必须 status=1；
     * 同一实例 4 小时（sys_config task.urge.interval.minutes，默认 240）内只能催办一次。
     * 给当前所有待处理任务（task_status=0）的处理人各发一条 URGE 消息，并写一条 action=URGE 的轨迹。
     */
    void urge(Long id);
}
