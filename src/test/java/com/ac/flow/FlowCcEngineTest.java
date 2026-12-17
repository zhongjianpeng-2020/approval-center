package com.ac.flow;

import com.ac.common.directory.UserDirectory;
import com.ac.common.directory.UserRef;
import com.ac.flow.cc.entity.FlowCc;
import com.ac.flow.cc.mapper.FlowCcMapper;
import com.ac.flow.callback.FlowCallbackNotifier;
import com.ac.flow.engine.ApproverResolver;
import com.ac.flow.engine.ConditionEvaluator;
import com.ac.flow.delegate.service.DelegateService;
import com.ac.flow.engine.FlowDsl;
import com.ac.flow.engine.FlowEngine;
import com.ac.flow.instance.entity.FlowInstance;
import com.ac.flow.instance.mapper.FlowInstanceMapper;
import com.ac.flow.task.entity.FlowTask;
import com.ac.flow.task.mapper.FlowTaskMapper;
import com.ac.message.service.MessageService;
import com.ac.open.callback.OpenCallbackNotifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 引擎契约：nodeType=cc 必须「写 flow_cc + 不生成 flow_task + 自动继续流转」，
 * 抄送人可以包含发起人本人，也可以解析为空（无人抄送时跳过，不阻塞流程）。
 */
public class FlowCcEngineTest {

    private FlowTaskMapper flowTaskMapper;
    private FlowInstanceMapper flowInstanceMapper;
    private FlowCcMapper flowCcMapper;
    private UserDirectory userDirectory;
    private FlowEngine engine;

    @BeforeEach
    public void setUp() {
        flowTaskMapper = mock(FlowTaskMapper.class);
        flowInstanceMapper = mock(FlowInstanceMapper.class);
        flowCcMapper = mock(FlowCcMapper.class);
        userDirectory = mock(UserDirectory.class);
        when(flowInstanceMapper.complete(any(), any(), any(), any(), any())).thenReturn(1);
        engine = new FlowEngine(flowTaskMapper, flowInstanceMapper, flowCcMapper,
                new ApproverResolver(userDirectory), mock(ConditionEvaluator.class),
                mock(DelegateService.class), mock(OpenCallbackNotifier.class), mock(FlowCallbackNotifier.class),
                mock(MessageService.class));
    }

    @Test
    public void ccNodeWritesCcAndContinuesWithoutTasks() {
        when(userDirectory.findEnabledUsersByIds(any())).thenReturn(
                Arrays.asList(new UserRef(1004L, "王芳")));
        FlowInstance instance = runningInstance(1002L);
        // approval → cc → end：从 approval 推进应经过 cc（写抄送）直接到 end 完成
        engine.advance(instance, dslThroughCc("USER", "[\"1004\"]"), "n_approval");

        ArgumentCaptor<FlowCc> captor = ArgumentCaptor.forClass(FlowCc.class);
        verify(flowCcMapper, times(1)).insert(captor.capture());
        FlowCc cc = captor.getValue();
        assertEquals(1004L, cc.getUserId().longValue(), "抄送接收人应为 1004 王芳");
        assertEquals("n_cc", cc.getNodeCode());
        assertEquals("抄送", cc.getNodeName());
        assertEquals(0, cc.getReadFlag().intValue(), "新抄送必须为未读");
        assertEquals(instance.getId(), cc.getInstanceId());

        verify(flowTaskMapper, never()).insert(any(FlowTask.class));
        verify(flowInstanceMapper, never()).updateCurrentNode(any(), anyString(), anyString());
        assertEquals(2, instance.getStatus().intValue(), "cc 节点不阻塞，应直接走到 end 完成");
        assertEquals("n_end", instance.getCurrentNodeCode());
    }

    @Test
    public void ccNodeAllowsInitiatorHimself() {
        // 抄送不是审批：INITIATOR 规则下发起人本人也应收到抄送（与审批人解析剔除自审不同）
        when(userDirectory.findEnabledUsersByIds(any())).thenReturn(
                Arrays.asList(new UserRef(1002L, "张雷")));
        FlowInstance instance = runningInstance(1002L);
        engine.advance(instance, dslThroughCc("INITIATOR", "[]"), "n_approval");

        ArgumentCaptor<FlowCc> captor = ArgumentCaptor.forClass(FlowCc.class);
        verify(flowCcMapper, times(1)).insert(captor.capture());
        assertEquals(1002L, captor.getValue().getUserId().longValue(), "抄送人允许是发起人本人");
    }

    @Test
    public void ccNodeWithNobodyIsSkippedAndDoesNotBlock() {
        // 无人可抄送（例如用户已停用）：一条记录都不写，流程照常走到 end
        when(userDirectory.findEnabledUsersByIds(any())).thenReturn(new ArrayList<UserRef>());
        FlowInstance instance = runningInstance(1002L);
        engine.advance(instance, dslThroughCc("USER", "[\"9999\"]"), "n_approval");

        verify(flowCcMapper, never()).insert(any(FlowCc.class));
        assertEquals(2, instance.getStatus().intValue(), "无人抄送也必须继续流转到 end");
    }

    private FlowInstance runningInstance(Long initiatorId) {
        FlowInstance instance = new FlowInstance();
        instance.setId(9L);
        instance.setInstanceNo("AP20261214000001");
        instance.setStatus(Integer.valueOf(1));
        instance.setInitiatorId(initiatorId);
        instance.setStartTime(LocalDateTime.now());
        instance.setFormDataJson("{}");
        return instance;
    }

    private FlowDsl dslThroughCc(String ruleType, String valuesJson) {
        String json = "{\"flowCode\":\"leave_cc_flow\",\"startNode\":\"n_start\",\"nodes\":["
                + "{\"nodeCode\":\"n_start\",\"nodeType\":\"start\",\"nodeName\":\"开始\"},"
                + "{\"nodeCode\":\"n_approval\",\"nodeType\":\"approval\",\"nodeName\":\"主管审批\","
                + "\"approverRule\":{\"ruleType\":\"USER\",\"values\":[\"1001\"]},\"signMode\":\"ANY\"},"
                + "{\"nodeCode\":\"n_cc\",\"nodeType\":\"cc\",\"nodeName\":\"抄送\","
                + "\"approverRule\":{\"ruleType\":\"" + ruleType + "\",\"values\":" + valuesJson + "}},"
                + "{\"nodeCode\":\"n_end\",\"nodeType\":\"end\",\"nodeName\":\"结束\"}],"
                + "\"edges\":["
                + "{\"edgeType\":\"normal\",\"from\":\"n_start\",\"to\":\"n_approval\"},"
                + "{\"edgeType\":\"normal\",\"from\":\"n_approval\",\"to\":\"n_cc\"},"
                + "{\"edgeType\":\"normal\",\"from\":\"n_cc\",\"to\":\"n_end\"}]}";
        return FlowDsl.parse(json);
    }
}
