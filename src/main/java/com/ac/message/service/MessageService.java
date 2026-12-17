package com.ac.message.service;

import com.ac.common.web.PageResult;
import com.ac.flow.instance.entity.FlowInstance;
import com.ac.message.dto.MessageQuery;
import com.ac.message.dto.MessageVO;

/**
 * 站内信服务：消息中心读写接口 + 业务事件触发的消息生成。
 *
 * <p>生成类方法（sendXxx）全部 best-effort：内部 try/catch Throwable 只打 WARN，
 * 绝不向调用方抛异常，不能影响审批主流程的成功与否。</p>
 */
public interface MessageService {

    /** 我的消息分页：按 create_time desc, id desc；keyword 模糊匹配 title/content。 */
    PageResult<MessageVO> pageMy(MessageQuery query);

    /** 我的未读消息数。 */
    long unreadCount();

    /** 置已读（仅本人；不存在 40400，非本人 40300，已读再调幂等成功）。 */
    void markRead(Long id);

    /** 本人全部未读置已读，返回实际更新条数。 */
    int markAllRead();

    /** 逻辑删除（仅本人；不存在 40400，非本人 40300）。 */
    void delete(Long id);

    /** 待办提醒（TODO）：给新处理人。 */
    void sendTodo(FlowInstance instance, String nodeName, Long assigneeId);

    /** 抄送知会（CC）：给每个被抄送人。 */
    void sendCc(FlowInstance instance, String nodeName, Long receiverId);

    /** 审批结果（RESULT）：给发起人；status 2 已通过 / 3 已拒绝 / 4 已撤销 / 5 已终止。 */
    void sendResult(FlowInstance instance, int status);

    /** 超时提醒（URGE）：给当前处理人。 */
    void sendUrge(FlowInstance instance, String nodeName, Long assigneeId);
}
