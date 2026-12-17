package com.ac.flow.instance.dto;

import com.ac.flow.cc.dto.CcUserVO;
import com.ac.flow.task.dto.CurrentTaskVO;
import com.ac.flow.task.dto.RecordVO;
import lombok.Data;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 实例详情（PLAN 3.3 第 29 号 / 3.4，字段名与前端 instance.js 逐字一致）：
 * instance / formSchema / formData / records / currentTasks / canApprove / canWithdraw。
 */
@Data
public class InstanceDetailVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private InstanceVO instance;

    /** form_def.schema_json 原文（字符串，前端自行 JSON.parse）。 */
    private String formSchema;

    private Map<String, Object> formData = new LinkedHashMap<String, Object>();

    private List<RecordVO> records = new ArrayList<RecordVO>();

    private List<CurrentTaskVO> currentTasks = new ArrayList<CurrentTaskVO>();

    /** 抄送人列表（V1.1 新增字段，原有字段一个都不少）：{userId, userName, readFlag, createTime}。 */
    private List<CcUserVO> ccUsers = new ArrayList<CcUserVO>();

    private Boolean canApprove = Boolean.FALSE;

    private Boolean canWithdraw = Boolean.FALSE;

    /** 是否可催办（P1，FR-APV-09）：当前用户是发起人或管理员（perms 含 *）且实例审批中（status=1）。
     * 只表达「有没有资格」，不含催办频率窗口判断（窗口内调用催办接口返回 40001）。 */
    private Boolean canUrge = Boolean.FALSE;
}
