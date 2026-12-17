package com.ac.flow.cc.controller;

import com.ac.common.web.PageResult;
import com.ac.common.web.Result;
import com.ac.flow.cc.dto.CcCountVO;
import com.ac.flow.cc.dto.CcItemVO;
import com.ac.flow.cc.dto.CcQuery;
import com.ac.flow.cc.service.CcService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 抄送接口：三个接口都只要登录（不带 @RequirePerm），因为数据范围本身就是「只看自己的」。
 * 1) GET /api/v1/cc/my     我的抄送分页；
 * 2) GET /api/v1/cc/count  我的未读抄送数；
 * 3) POST /api/v1/cc/{id}/read 置已读（非本人 40300）。
 */
@RestController
@RequestMapping("/api/v1/cc")
public class CcController {

    private final CcService ccService;

    public CcController(CcService ccService) {
        this.ccService = ccService;
    }

    @GetMapping("/my")
    public Result<PageResult<CcItemVO>> my(@ModelAttribute CcQuery query) {
        return Result.ok(ccService.pageMy(query));
    }

    @GetMapping("/count")
    public Result<CcCountVO> count() {
        return Result.ok(new CcCountVO(Long.valueOf(ccService.unreadCount())));
    }

    @PostMapping("/{id}/read")
    public Result<Void> read(@PathVariable("id") Long id) {
        ccService.markRead(id);
        return Result.ok();
    }
}
