package com.ac.flow.task.service;

import com.ac.common.web.PageResult;
import com.ac.flow.task.dto.AddSignReq;
import com.ac.flow.task.dto.ApproveReq;
import com.ac.flow.task.dto.DoneTaskVO;
import com.ac.flow.task.dto.ReturnReq;
import com.ac.flow.task.dto.TaskActionResult;
import com.ac.flow.task.dto.TaskBriefVO;
import com.ac.flow.task.dto.TaskCountVO;
import com.ac.flow.task.dto.TaskQuery;
import com.ac.flow.task.dto.TransferReq;

/**
 * 待办与审批动作服务（PLAN 3.3 第 33-38 号）。
 */
public interface TaskService {

    PageResult<TaskBriefVO> pageTodo(TaskQuery query);

    PageResult<DoneTaskVO> pageDone(TaskQuery query);

    TaskCountVO count();

    /** 同意：或签直接完成节点，会签需同节点无待处理任务；节点完成则推进。 */
    TaskActionResult approve(Long taskId, ApproveReq req);

    /** 拒绝：任务置 2、实例置 3，同实例其他待办失效。 */
    TaskActionResult reject(Long taskId, ApproveReq req);

    /** 退回：任务置 4，目标节点重建任务并写 RETURN 记录。 */
    TaskActionResult returnTask(Long taskId, ReturnReq req);

    /**
     * 转办：原任务置 3（原处理人待办消失），为新处理人新建 status=0 的 TRANSFER 任务，
     * 写 TRANSFER 记录；303 之外的状态一律拒绝（61003/61004）。
     */
    TaskActionResult transfer(Long taskId, TransferReq req);

    /**
     * 加签（当前节点）：
     * - 后加签（signType=AFTER，缺省）：为 assigneeIds 各建一条 status=0 的 ADD_SIGN 任务，
     *   本人任务保持待办，节点要等主任务与全部加签任务都处理完才推进；
     * - 前加签（signType=BEFORE）：先为 assigneeIds 各建一条 status=0 的 ADD_SIGN 任务，
     *   本人任务置 6（已加签等待、本人待办消失、不可办理）；全部前加签任务处理完后本人任务恢复 0，
     *   本人处理完才按既有节点推进逻辑继续；前加签任务被拒绝与普通拒绝一致（实例终止 3）。
     * 其它 signType 取值返回 40001。
     */
    TaskActionResult addSign(Long taskId, AddSignReq req);

    /**
     * 超时自动通过（需求 4.6.5，供定时任务调用）：与人工 approve 完全同一套引擎推进，
     * 只是操作人不来自登录上下文；并发安全依赖 flow_task 条件更新（任务已被处理 → 61004）。
     */
    TaskActionResult approveBySystem(Long taskId, String opinion);

    /**
     * 超时自动转办（需求 4.6.5）：复用人工转办逻辑（原任务置 3、为上级新建待办、写 TRANSFER 记录）。
     */
    TaskActionResult transferBySystem(Long taskId, Long assigneeId, String opinion);
}
