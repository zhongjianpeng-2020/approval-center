package com.ac.flow.draft.service;

import com.ac.common.web.PageResult;
import com.ac.flow.draft.dto.DraftListVO;
import com.ac.flow.draft.dto.DraftQuery;
import com.ac.flow.draft.dto.DraftSaveReq;
import com.ac.flow.draft.dto.DraftVO;

/**
 * 草稿服务（P1 FR-APV-03）：仅本人可读写；所有方法按 UserContext 当前用户校验归属。
 */
public interface DraftService {

    /** 保存草稿：id 有则更新（校验归属），无则新建；返回草稿 id。 */
    Long save(DraftSaveReq req);

    /** 我的草稿分页：按 updated_time desc，keyword 模糊匹配 title / flowName；列表不返回 formData。 */
    PageResult<DraftListVO> page(DraftQuery query);

    /** 草稿详情：读取本人草稿并反序列化 formData。 */
    DraftVO detail(Long id);

    /** 删除本人草稿（逻辑删除）。 */
    void delete(Long id);

    /**
     * 提交成功后清理草稿：仅当草稿存在且属于 userId 时逻辑删除。
     * 不属于自己或已不存在时静默忽略（不阻断提交）；不新开事务，加入调用方事务。
     */
    boolean deleteIfOwned(Long draftId, Long userId);

    /** 清理超期草稿（updated_time 早于 retentionDays 天前，逻辑删除），返回清理条数。 */
    int cleanExpired(int retentionDays);
}
