package com.ac.open.callback;

/**
 * 实例结束事件通知（回调生成的唯一入口）。
 * 实现必须吞掉全部异常：回调/日志失败绝不能影响审批主流程。
 */
public interface OpenCallbackNotifier {

    /**
     * 实例结束（status=2 通过 / 3 拒绝 / 5 终止）时调用；内部自行判断实例是否由开放应用创建、
     * 应用是否配置了 callback_url，并完成 open_callback_log 落库与异步推送调度。
     */
    void instanceFinished(Long instanceId);
}
