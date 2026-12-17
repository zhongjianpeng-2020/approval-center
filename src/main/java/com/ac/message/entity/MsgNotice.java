package com.ac.message.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 站内信（msg_notice）：消息中心一条消息一行。
 * msgType：TODO 待办提醒 / RESULT 审批结果 / CC 抄送知会 / URGE 催办超时 / SYSTEM 系统公告。
 * readFlag：0 未读 1 已读。
 */
@Data
@TableName("msg_notice")
public class MsgNotice implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 接收人用户 ID。 */
    private Long userId;

    private String title;

    private String content;

    /** TODO / RESULT / CC / URGE / SYSTEM。 */
    private String msgType;

    private Long instanceId;

    private String instanceNo;

    /** 0 未读 1 已读。 */
    private Integer readFlag;

    private LocalDateTime readTime;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedTime;

    @TableLogic
    private Integer deleted;

    private Integer versionNo;
}
