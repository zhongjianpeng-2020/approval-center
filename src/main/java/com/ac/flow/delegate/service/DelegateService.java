package com.ac.flow.delegate.service;

import com.ac.common.directory.UserRef;
import com.ac.flow.delegate.DelegateTarget;
import com.ac.flow.delegate.dto.DelegateCreateReq;
import com.ac.flow.delegate.dto.DelegateVO;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 委托服务（需求 4.6.4）。接口约定逐字：
 * 1) GET /api/v1/delegates      登录即可，我作为委托人的全部委托；
 * 2) POST /api/v1/delegates     登录即可，委托人 = 当前登录人；
 * 3) DELETE /api/v1/delegates/{id} 只能删自己的，他人 → 40300；
 * 4) GET /api/v1/delegates/mine 登录即可，我作为受托人的生效中委托。
 * 运行时：任务生成（引擎建任务 / 加签 / 转办）时若原处理人有生效中委托，直接派给受托人。
 */
public interface DelegateService {

    /** 我作为委托人的委托列表（全部状态，按创建倒序）。 */
    List<DelegateVO> listMine();

    /** 新建委托：校验 40001（不能委托给自己 / 被委托人不存在或已停用 / 结束不晚于开始）。 */
    DelegateVO create(DelegateCreateReq req);

    /** 删除自己的委托；非本人 → 40300；不存在 → 40400。 */
    void delete(Long id);

    /** 我作为受托人的「生效中」委托（status=1 且当前时间落在 [startTime, endTime]）。 */
    List<DelegateVO> listActiveAsDelegate();

    /**
     * 委托命中判定：user 在 at 时刻是否有生效中、且流程匹配（flow_scope 空=全部）的委托。
     * 命中返回 DelegateTarget（assignee=受托人，original=user）；未命中返回 null。
     * 若受托账号已停用则视为未命中（不把任务派给不可用的人）。
     */
    DelegateTarget applyDelegate(UserRef user, String flowCode, LocalDateTime at);
}
