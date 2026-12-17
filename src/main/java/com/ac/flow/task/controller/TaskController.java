package com.ac.flow.task.controller;

import com.ac.common.security.RequirePerm;
import com.ac.common.web.PageResult;
import com.ac.common.web.Result;
import com.ac.flow.task.dto.AddSignReq;
import com.ac.flow.task.dto.ApproveReq;
import com.ac.flow.task.dto.DoneTaskVO;
import com.ac.flow.task.dto.ReturnReq;
import com.ac.flow.task.dto.TaskActionResult;
import com.ac.flow.task.dto.TaskBriefVO;
import com.ac.flow.task.dto.TaskCountVO;
import com.ac.flow.task.dto.TaskQuery;
import com.ac.flow.task.dto.TransferReq;
import com.ac.flow.task.service.TaskService;
import com.ac.flow.timeout.dto.TimeoutScanResultVO;
import com.ac.flow.timeout.service.TimeoutService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 待办与审批动作接口（PLAN 3.3 第 33-38 号）。
 */
@RestController
@RequestMapping("/api/v1/tasks")
public class TaskController {

    private final TaskService taskService;

    private final TimeoutService timeoutService;

    public TaskController(TaskService taskService, TimeoutService timeoutService) {
        this.taskService = taskService;
        this.timeoutService = timeoutService;
    }

    @GetMapping("/todo")
    @RequirePerm("apv:task:list")
    public Result<PageResult<TaskBriefVO>> todo(@ModelAttribute TaskQuery query) {
        return Result.ok(taskService.pageTodo(query));
    }

    @GetMapping("/done")
    @RequirePerm("apv:task:list")
    public Result<PageResult<DoneTaskVO>> done(@ModelAttribute TaskQuery query) {
        return Result.ok(taskService.pageDone(query));
    }

    @GetMapping("/count")
    public Result<TaskCountVO> count() {
        return Result.ok(taskService.count());
    }

    @PostMapping("/{taskId}/approve")
    @RequirePerm("apv:task:approve")
    public Result<TaskActionResult> approve(@PathVariable("taskId") Long taskId,
                                            @RequestBody(required = false) ApproveReq req) {
        return Result.ok(taskService.approve(taskId, req));
    }

    @PostMapping("/{taskId}/reject")
    @RequirePerm("apv:task:approve")
    public Result<TaskActionResult> reject(@PathVariable("taskId") Long taskId,
                                           @RequestBody(required = false) ApproveReq req) {
        return Result.ok(taskService.reject(taskId, req));
    }

    @PostMapping("/{taskId}/return")
    @RequirePerm("apv:task:approve")
    public Result<TaskActionResult> returnTask(@PathVariable("taskId") Long taskId,
                                               @RequestBody(required = false) ReturnReq req) {
        return Result.ok(taskService.returnTask(taskId, req));
    }

    /** 转办：把本人的待办转给他人（原任务置 3，新人新建 status=0 的 TRANSFER 任务）。 */
    @PostMapping("/{taskId}/transfer")
    @RequirePerm("apv:task:approve")
    public Result<TaskActionResult> transfer(@PathVariable("taskId") Long taskId,
                                             @RequestBody(required = false) TransferReq req) {
        return Result.ok(taskService.transfer(taskId, req));
    }

    /**
     * 加签：signType=BEFORE 前加签（本人任务置等待 6，全部前加签处理完后恢复 0），
     * signType=AFTER（缺省）后加签（主任务同意后等全部加签处理完再推进）；其它取值 40001。
     */
    @PostMapping("/{taskId}/add-sign")
    @RequirePerm("apv:task:approve")
    public Result<TaskActionResult> addSign(@PathVariable("taskId") Long taskId,
                                            @RequestBody(required = false) AddSignReq req) {
        return Result.ok(taskService.addSign(taskId, req));
    }

    /**
     * 我名下已超时的待办（需求 4.6.5）：口径 = task_status=0 且 due_time &lt; 当前时间；
     * 登录即可，分页参数 pageNum / pageSize 与 /tasks/todo 一致。
     */
    @GetMapping("/timeout")
    public Result<PageResult<TaskBriefVO>> timeout(@ModelAttribute TaskQuery query) {
        TaskQuery condition = query == null ? new TaskQuery() : query;
        // 强制只看超时，忽略调用方传入的 timeoutOnly
        condition.setTimeoutOnly(Integer.valueOf(1));
        return Result.ok(taskService.pageTodo(condition));
    }

    /**
     * 手工触发一次超时扫描（管理员，需求 4.6.5）：便于演示与验收。
     * 需要 system:user:list 权限；返回本轮扫描条数与各动作命中条数。
     */
    @PostMapping("/timeout/scan")
    @RequirePerm("system:user:list")
    public Result<TimeoutScanResultVO> scanTimeout() {
        return Result.ok(timeoutService.scan());
    }
}
