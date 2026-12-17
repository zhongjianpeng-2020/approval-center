package com.ac.flow.callback;

import com.ac.flow.engine.NodeDef;
import com.ac.flow.instance.entity.FlowInstance;

/**
 * 流程引擎回调节点入口：记录一条待发日志，并在事务提交后异步发 HTTP 请求。
 * 实现必须吞掉任何异常，保证回调失败/日志落库失败都不影响审批主流程。
 */
public interface FlowCallbackNotifier {

    /** 流程走到 callback 节点时调用（当前处于审批主事务内，不得同步等待 HTTP）。 */
    void nodeReached(FlowInstance instance, NodeDef node);
}
