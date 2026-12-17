package com.ac.message.service.impl;

import com.ac.common.security.CurrentUser;
import com.ac.common.security.UserContext;
import com.ac.common.web.BizException;
import com.ac.common.web.PageResult;
import com.ac.common.web.ResultCode;
import com.ac.flow.instance.entity.FlowInstance;
import com.ac.message.dto.MessageQuery;
import com.ac.message.dto.MessageVO;
import com.ac.message.entity.MsgNotice;
import com.ac.message.mapper.MsgNoticeMapper;
import com.ac.message.service.MessageService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 站内信实现。
 *
 * <p>读接口只按登录用户过滤；置已读 / 删除只允许操作本人的消息（非本人 40300、不存在 40400）。</p>
 * <p>消息生成去重：同一 (user, msg_type, instance_id) 且同标题、仍未读的消息已存在则跳过，
 * 已读后不再命中（用户已看过，可再次提醒）。todo 生成失败只打 WARN，主流程不受影响。</p>
 */
@Service
public class MessageServiceImpl implements MessageService {

    private static final Logger log = LoggerFactory.getLogger(MessageServiceImpl.class);

    private static final String MSG_TODO = "TODO";
    private static final String MSG_RESULT = "RESULT";
    private static final String MSG_CC = "CC";
    private static final String MSG_URGE = "URGE";

    /** 与 schema 列宽一致：title VARCHAR(200)、content VARCHAR(500)、instance_no VARCHAR(40)。 */
    private static final int TITLE_MAX = 200;
    private static final int CONTENT_MAX = 500;
    private static final int INSTANCE_NO_MAX = 40;

    private final MsgNoticeMapper msgNoticeMapper;

    public MessageServiceImpl(MsgNoticeMapper msgNoticeMapper) {
        this.msgNoticeMapper = msgNoticeMapper;
    }

    @Override
    public PageResult<MessageVO> pageMy(MessageQuery query) {
        CurrentUser user = requireUser();
        MessageQuery condition = query == null ? new MessageQuery() : query;
        Page<MsgNotice> page = com.ac.common.util.PageUtils.page(condition.getPageNum(), condition.getPageSize());
        QueryWrapper<MsgNotice> wrapper = new QueryWrapper<MsgNotice>();
        wrapper.select("id", "title", "content", "msg_type", "instance_id", "instance_no", "read_flag", "created_time");
        wrapper.eq("user_id", user.getId());
        if (!isBlank(condition.getMsgType())) {
            wrapper.eq("msg_type", condition.getMsgType().trim().toUpperCase());
        }
        if (condition.getReadFlag() != null) {
            wrapper.eq("read_flag", condition.getReadFlag());
        }
        if (!isBlank(condition.getKeyword())) {
            final String kw = condition.getKeyword().trim();
            wrapper.and(w -> w.like("title", kw).or().like("content", kw));
        }
        wrapper.orderByDesc("created_time", "id");
        IPage<MsgNotice> result = msgNoticeMapper.selectPage(page, wrapper);
        List<MessageVO> list = new ArrayList<MessageVO>();
        for (MsgNotice notice : result.getRecords()) {
            list.add(toVO(notice));
        }
        return new PageResult<MessageVO>(list, result.getTotal(), result.getCurrent(), result.getSize());
    }

    @Override
    public long unreadCount() {
        CurrentUser user = requireUser();
        return msgNoticeMapper.countUnread(user.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markRead(Long id) {
        CurrentUser user = requireUser();
        MsgNotice notice = requireOwned(id);
        if (notice.getReadFlag() != null && notice.getReadFlag().intValue() == 1) {
            // 幂等：已读再调保持成功，不再改读时间
            return;
        }
        int rows = msgNoticeMapper.markRead(notice.getId(), user.getId(), LocalDateTime.now());
        log.info("[message] 置已读 msgId={} userId={} rows={}", notice.getId(), user.getId(), rows);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int markAllRead() {
        CurrentUser user = requireUser();
        int updated = msgNoticeMapper.markAllRead(user.getId(), LocalDateTime.now());
        log.info("[message] 全部已读 userId={} updated={}", user.getId(), updated);
        return updated;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        CurrentUser user = requireUser();
        MsgNotice notice = requireOwned(id);
        msgNoticeMapper.deleteById(notice.getId());
        log.info("[message] 逻辑删除 msgId={} userId={}", notice.getId(), user.getId());
    }

    // ==================== 消息生成（best-effort，绝不抛异常） ====================

    @Override
    public void sendTodo(FlowInstance instance, String nodeName, Long assigneeId) {
        try {
            if (instance == null || instance.getId() == null || assigneeId == null) {
                return;
            }
            String title = cut("待办提醒：" + safe(instance.getTitle()), TITLE_MAX);
            String content = cut("您有一条新的审批待办：" + safe(nodeName), CONTENT_MAX);
            insertNotification(instance, assigneeId, MSG_TODO, title, content);
        } catch (Throwable t) {
            log.warn("[message] 生成待办提醒失败 instanceNo={} assigneeId={}：{}",
                    instanceNoOf(instance), assigneeId, t.getMessage());
        }
    }

    @Override
    public void sendCc(FlowInstance instance, String nodeName, Long receiverId) {
        try {
            if (instance == null || instance.getId() == null || receiverId == null) {
                return;
            }
            String title = cut("抄送知会：" + safe(instance.getTitle()), TITLE_MAX);
            String content = cut("您有一条新的抄送知会：" + safe(nodeName), CONTENT_MAX);
            insertNotification(instance, receiverId, MSG_CC, title, content);
        } catch (Throwable t) {
            log.warn("[message] 生成抄送知会失败 instanceNo={} receiverId={}：{}",
                    instanceNoOf(instance), receiverId, t.getMessage());
        }
    }

    @Override
    public void sendResult(FlowInstance instance, int status) {
        try {
            if (instance == null || instance.getId() == null || instance.getInitiatorId() == null) {
                return;
            }
            String resultText = resultText(status);
            if (resultText == null) {
                return;
            }
            String title = cut("审批结果：" + safe(instance.getTitle()) + "（" + resultText + "）", TITLE_MAX);
            String content = cut("您发起的「" + safe(instance.getTitle()) + "」审批" + resultText
                    + "，实例编号：" + safe(instance.getInstanceNo()), CONTENT_MAX);
            insertNotification(instance, instance.getInitiatorId(), MSG_RESULT, title, content);
        } catch (Throwable t) {
            log.warn("[message] 生成审批结果消息失败 instanceNo={} status={}：{}",
                    instanceNoOf(instance), status, t.getMessage());
        }
    }

    @Override
    public void sendUrge(FlowInstance instance, String nodeName, Long assigneeId) {
        try {
            if (instance == null || instance.getId() == null || assigneeId == null) {
                return;
            }
            String title = cut("超时提醒：" + safe(instance.getTitle()), TITLE_MAX);
            String content = cut("您有一条审批待办已超时：" + safe(nodeName) + "，请及时处理", CONTENT_MAX);
            insertNotification(instance, assigneeId, MSG_URGE, title, content);
        } catch (Throwable t) {
            log.warn("[message] 生成超时提醒失败 instanceNo={} assigneeId={}：{}",
                    instanceNoOf(instance), assigneeId, t.getMessage());
        }
    }

    /** 真正落库：先按未读同标题去重，再插入；读状态一律 0。异常由调用方兜底。 */
    private void insertNotification(FlowInstance instance, Long userId, String msgType, String title, String content) {
        int existing = msgNoticeMapper.countUnreadSame(userId, msgType, instance.getId(), title);
        if (existing > 0) {
            log.debug("[message] 未读同标题消息已存在，跳过去重 userId={} type={} instanceNo={}",
                    userId, msgType, instance.getInstanceNo());
            return;
        }
        MsgNotice notice = new MsgNotice();
        notice.setUserId(userId);
        notice.setTitle(title);
        notice.setContent(content);
        notice.setMsgType(msgType);
        notice.setInstanceId(instance.getId());
        notice.setInstanceNo(cut(instance.getInstanceNo(), INSTANCE_NO_MAX));
        notice.setReadFlag(Integer.valueOf(0));
        msgNoticeMapper.insert(notice);
        log.info("[message] 生成站内信 msgId={} userId={} type={} instanceNo={}", notice.getId(), userId,
                msgType, instance.getInstanceNo());
    }

    /** 终态状态码 → 结果文案：2 已通过 / 3 已拒绝 / 4 已撤销 / 5 已终止；其它不生成。 */
    private String resultText(int status) {
        switch (status) {
            case 2:
                return "已通过";
            case 3:
                return "已拒绝";
            case 4:
                return "已撤销";
            case 5:
                return "已终止";
            default:
                return null;
        }
    }

    private MsgNotice requireOwned(Long id) {
        CurrentUser user = requireUser();
        MsgNotice notice = id == null ? null : msgNoticeMapper.selectById(id);
        if (notice == null) {
            throw new BizException(ResultCode.NOT_FOUND, "消息不存在或已被删除");
        }
        if (!user.getId().equals(notice.getUserId())) {
            throw new BizException(ResultCode.FORBIDDEN, "无权操作该消息：非本人");
        }
        return notice;
    }

    private CurrentUser requireUser() {
        CurrentUser user = UserContext.get();
        if (user == null || user.getId() == null) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        return user;
    }

    private MessageVO toVO(MsgNotice notice) {
        MessageVO vo = new MessageVO();
        vo.setId(notice.getId());
        vo.setTitle(notice.getTitle());
        vo.setContent(notice.getContent());
        vo.setMsgType(notice.getMsgType());
        vo.setInstanceId(notice.getInstanceId());
        vo.setInstanceNo(notice.getInstanceNo());
        vo.setReadFlag(notice.getReadFlag() == null ? Integer.valueOf(0) : notice.getReadFlag());
        vo.setCreateTime(notice.getCreatedTime());
        return vo;
    }

    private String cut(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }

    private String instanceNoOf(FlowInstance instance) {
        return instance == null ? null : instance.getInstanceNo();
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
