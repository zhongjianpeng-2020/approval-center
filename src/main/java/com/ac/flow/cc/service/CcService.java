package com.ac.flow.cc.service;

import com.ac.common.web.PageResult;
import com.ac.flow.cc.dto.CcItemVO;
import com.ac.flow.cc.dto.CcQuery;
import com.ac.flow.cc.dto.CcUserVO;

import java.util.List;

/**
 * 抄送服务：我的抄送分页、未读数、置已读、实例详情的抄送人列表与参与人判定。
 */
public interface CcService {

    /** 发起时手动追加抄送（需求 4.7）落 flow_cc 的固定节点编码。 */
    String NODE_CODE_INITIATOR = "initiator_cc";

    /** 发起时手动追加抄送对应的展示节点名。 */
    String NODE_NAME_INITIATOR = "发起人抄送";

    /** 我的抄送分页（只看自己的）。 */
    PageResult<CcItemVO> pageMy(CcQuery query);

    /** 我的未读抄送数。 */
    long unreadCount();

    /** 置已读（只能改自己的，非本人 40300）。 */
    void markRead(Long id);

    /** 实例详情的 ccUsers[]。 */
    List<CcUserVO> listByInstance(Long instanceId);

    /** 参与人判定：该实例是否抄送给此人。 */
    int countByInstanceAndUser(Long instanceId, Long userId);

    /**
     * 发起时手动追加抄送人：为每个 userId 写一条 flow_cc（nodeCode=initiator_cc，nodeName=发起人抄送，remark 空）。
     * 只写抄送记录，不产生 flow_task、不参与流转；同一实例同一人已推送过则跳过（幂等，重复提交不产生重复记录）。
     * 必须在发起事务内调用（本方法自身不开事务），userId 的合法性由调用方（发起入口）前置校验。
     *
     * @return 本次实际写入的抄送记录条数
     */
    int writeInitiatorCc(Long instanceId, List<Long> userIds);
}
