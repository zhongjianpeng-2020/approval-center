package com.ac.message.controller;

import com.ac.common.web.PageResult;
import com.ac.common.web.Result;
import com.ac.message.dto.MessageQuery;
import com.ac.message.dto.MessageVO;
import com.ac.message.dto.ReadAllVO;
import com.ac.message.dto.UnreadCountVO;
import com.ac.message.service.MessageService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 站内信 / 消息中心接口（都只要登录，不带 @RequirePerm）：
 * 1) GET    /api/v1/messages               我的消息分页（msgType / readFlag / keyword 可选）；
 * 2) GET    /api/v1/messages/count         我的未读消息数；
 * 3) POST   /api/v1/messages/{id}/read     置已读（仅本人；不存在 40400，非本人 40300，幂等）；
 * 4) POST   /api/v1/messages/read-all      本人全部未读置已读，data={updated}；
 * 5) DELETE /api/v1/messages/{id}          逻辑删除（仅本人）。
 */
@RestController
@RequestMapping("/api/v1/messages")
public class MessageController {

    private final MessageService messageService;

    public MessageController(MessageService messageService) {
        this.messageService = messageService;
    }

    @GetMapping
    public Result<PageResult<MessageVO>> page(@ModelAttribute MessageQuery query) {
        return Result.ok(messageService.pageMy(query));
    }

    @GetMapping("/count")
    public Result<UnreadCountVO> count() {
        return Result.ok(new UnreadCountVO(Long.valueOf(messageService.unreadCount())));
    }

    @PostMapping("/{id}/read")
    public Result<Void> read(@PathVariable("id") Long id) {
        messageService.markRead(id);
        return Result.ok();
    }

    @PostMapping("/read-all")
    public Result<ReadAllVO> readAll() {
        return Result.ok(new ReadAllVO(Integer.valueOf(messageService.markAllRead())));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("id") Long id) {
        messageService.delete(id);
        return Result.ok();
    }
}
