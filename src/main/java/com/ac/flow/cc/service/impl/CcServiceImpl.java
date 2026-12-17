package com.ac.flow.cc.service.impl;

import com.ac.common.directory.UserDirectory;
import com.ac.common.directory.UserRef;
import com.ac.common.security.CurrentUser;
import com.ac.common.security.UserContext;
import com.ac.common.util.PageUtils;
import com.ac.common.web.BizException;
import com.ac.common.web.PageResult;
import com.ac.common.web.ResultCode;
import com.ac.flow.cc.dto.CcItemVO;
import com.ac.flow.cc.dto.CcQuery;
import com.ac.flow.cc.dto.CcUserVO;
import com.ac.flow.cc.entity.FlowCc;
import com.ac.flow.cc.mapper.FlowCcMapper;
import com.ac.flow.cc.service.CcService;
import com.ac.flow.instance.entity.FlowInstance;
import com.ac.flow.instance.mapper.FlowInstanceMapper;
import com.ac.message.service.MessageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 抄送服务实现：读接口只按登录用户过滤，写接口（置已读）只允许改自己的记录。
 */
@Service
public class CcServiceImpl implements CcService {

    private static final Logger log = LoggerFactory.getLogger(CcServiceImpl.class);

    private final FlowCcMapper flowCcMapper;
    private final UserDirectory userDirectory;
    private final FlowInstanceMapper flowInstanceMapper;
    private final MessageService messageService;

    public CcServiceImpl(FlowCcMapper flowCcMapper, UserDirectory userDirectory,
                         FlowInstanceMapper flowInstanceMapper, MessageService messageService) {
        this.flowCcMapper = flowCcMapper;
        this.userDirectory = userDirectory;
        this.flowInstanceMapper = flowInstanceMapper;
        this.messageService = messageService;
    }

    @Override
    public PageResult<CcItemVO> pageMy(CcQuery query) {
        CurrentUser user = requireUser();
        CcQuery condition = query == null ? new CcQuery() : query;
        long pageNum = condition.getPageNum() == null || condition.getPageNum().longValue() <= 0L
                ? PageUtils.DEFAULT_PAGE_NUM : condition.getPageNum().longValue();
        long pageSize = condition.getPageSize() == null || condition.getPageSize().longValue() <= 0L
                ? PageUtils.DEFAULT_PAGE_SIZE : condition.getPageSize().longValue();
        if (pageSize > PageUtils.MAX_PAGE_SIZE) {
            pageSize = PageUtils.MAX_PAGE_SIZE;
        }
        String kw = isBlank(condition.getKeyword()) ? null : "%" + condition.getKeyword().trim() + "%";
        Long total = flowCcMapper.countMy(user.getId(), kw);
        long totalValue = total == null ? 0L : total.longValue();
        long offset = (pageNum - 1L) * pageSize;
        List<CcItemVO> list = new ArrayList<CcItemVO>();
        if (totalValue > 0L && offset < totalValue) {
            list = flowCcMapper.pageMy(user.getId(), kw, pageSize, offset);
        }
        return new PageResult<CcItemVO>(list, totalValue, pageNum, pageSize);
    }

    @Override
    public long unreadCount() {
        CurrentUser user = requireUser();
        return flowCcMapper.countUnread(user.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markRead(Long id) {
        CurrentUser user = requireUser();
        FlowCc cc = id == null ? null : flowCcMapper.selectById(id);
        if (cc == null) {
            throw new BizException(ResultCode.NOT_FOUND, "抄送记录不存在或已被删除");
        }
        if (!user.getId().equals(cc.getUserId())) {
            throw new BizException(ResultCode.FORBIDDEN, "无权操作该抄送记录：非本人");
        }
        if (cc.getReadFlag() != null && cc.getReadFlag().intValue() == 1) {
            // 幂等：重复置已读不报错，也不再改时间
            return;
        }
        int rows = flowCcMapper.markRead(cc.getId(), user.getId(), LocalDateTime.now());
        log.info("[cc] 置已读 ccId={} userId={} rows={}", cc.getId(), user.getId(), rows);
    }

    @Override
    public List<CcUserVO> listByInstance(Long instanceId) {
        List<CcUserVO> list = new ArrayList<CcUserVO>();
        if (instanceId == null) {
            return list;
        }
        List<FlowCc> records = flowCcMapper.selectByInstance(instanceId);
        if (records.isEmpty()) {
            return list;
        }
        Map<Long, String> nameMap = new LinkedHashMap<Long, String>();
        List<Long> userIds = new ArrayList<Long>();
        for (FlowCc cc : records) {
            if (cc.getUserId() != null && !nameMap.containsKey(cc.getUserId())) {
                nameMap.put(cc.getUserId(), null);
                userIds.add(cc.getUserId());
            }
        }
        for (UserRef ref : userDirectory.findEnabledUsersByIds(userIds)) {
            nameMap.put(ref.getId(), ref.getRealName());
        }
        for (FlowCc cc : records) {
            CcUserVO vo = new CcUserVO();
            vo.setUserId(cc.getUserId());
            vo.setUserName(nameMap.get(cc.getUserId()));
            vo.setReadFlag(cc.getReadFlag() == null ? Integer.valueOf(0) : cc.getReadFlag());
            vo.setCreateTime(cc.getCreatedTime());
            list.add(vo);
        }
        return list;
    }

    @Override
    public int countByInstanceAndUser(Long instanceId, Long userId) {
        if (instanceId == null || userId == null) {
            return 0;
        }
        return flowCcMapper.countByInstanceAndUser(instanceId, userId);
    }

    @Override
    public int writeInitiatorCc(Long instanceId, List<Long> userIds) {
        if (instanceId == null || userIds == null || userIds.isEmpty()) {
            return 0;
        }
        // 站内信需要实例标题/单号：实例在提交事务内已落库，按 id 读取即可
        FlowInstance instance = flowInstanceMapper.selectById(instanceId);
        int written = 0;
        for (Long userId : userIds) {
            if (userId == null) {
                continue;
            }
            // 幂等：同一实例的「发起人抄送」节点同一人只推一次（重复提交 / 事务内重入都不会产生重复记录）
            if (flowCcMapper.countByInstanceNodeUser(instanceId, NODE_CODE_INITIATOR, userId) > 0) {
                continue;
            }
            FlowCc cc = new FlowCc();
            cc.setInstanceId(instanceId);
            cc.setNodeCode(NODE_CODE_INITIATOR);
            cc.setNodeName(NODE_NAME_INITIATOR);
            cc.setUserId(userId);
            cc.setReadFlag(Integer.valueOf(0));
            flowCcMapper.insert(cc);
            written++;
            // 站内信：抄送知会（best-effort，异常不影响抄送记录与提交）
            if (instance != null) {
                messageService.sendCc(instance, cc.getNodeName(), userId);
            }
        }
        log.info("[cc] 实例 {} 发起人手动追加抄送 {} 条（nodeCode={}，不产生任务）",
                instanceId, written, NODE_CODE_INITIATOR);
        return written;
    }

    private CurrentUser requireUser() {
        CurrentUser user = UserContext.get();
        if (user == null || user.getId() == null) {
            throw new BizException(ResultCode.UNAUTHORIZED);
        }
        return user;
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
