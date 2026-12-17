package com.ac.flow.task.service.impl;

import com.ac.common.web.TraceIdContext;
import com.ac.flow.task.dto.RecordVO;
import com.ac.flow.task.entity.FlowRecord;
import com.ac.flow.task.mapper.FlowRecordMapper;
import com.ac.flow.task.service.RecordService;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 审批记录实现：只做写入与只读查询，不写业务分支。
 */
@Service
public class RecordServiceImpl implements RecordService {

    private static final int MAX_OPINION = 500;

    private final FlowRecordMapper flowRecordMapper;

    public RecordServiceImpl(FlowRecordMapper flowRecordMapper) {
        this.flowRecordMapper = flowRecordMapper;
    }

    @Override
    public void write(Long instanceId, Long taskId, String nodeCode, String nodeName, String action,
                      Long operatorId, String operatorName, String opinion, String targetNodeCode) {
        FlowRecord record = new FlowRecord();
        record.setInstanceId(instanceId);
        record.setTaskId(taskId);
        record.setNodeCode(nodeCode);
        record.setNodeName(nodeName);
        record.setAction(action);
        record.setOperatorId(operatorId);
        record.setOperatorName(operatorName == null ? "系统" : operatorName);
        record.setOpinion(truncate(opinion));
        record.setTargetNodeCode(targetNodeCode);
        record.setClientType("WEB");
        record.setTraceId(TraceIdContext.getOrCreate());
        flowRecordMapper.insert(record);
    }

    @Override
    public List<RecordVO> listByInstance(Long instanceId) {
        List<RecordVO> list = new ArrayList<RecordVO>();
        for (FlowRecord record : flowRecordMapper.selectByInstance(instanceId)) {
            RecordVO vo = new RecordVO();
            vo.setRecordId(record.getId());
            vo.setNodeCode(record.getNodeCode());
            vo.setNodeName(record.getNodeName());
            vo.setAction(record.getAction());
            vo.setOperatorId(record.getOperatorId());
            vo.setOperatorName(record.getOperatorName());
            vo.setOpinion(record.getOpinion());
            vo.setTargetNodeCode(record.getTargetNodeCode());
            vo.setCreateTime(record.getCreatedTime());
            list.add(vo);
        }
        return list;
    }

    @Override
    public int countByOperator(Long instanceId, Long operatorId) {
        if (instanceId == null || operatorId == null) {
            return 0;
        }
        return flowRecordMapper.countByOperator(instanceId, operatorId);
    }

    @Override
    public List<String> completedApprovalNodes(Long instanceId) {
        return flowRecordMapper.distinctApprovedNodeCodes(instanceId);
    }

    @Override
    public boolean hasApproveOrReject(Long instanceId) {
        return flowRecordMapper.countApprovedOrRejected(instanceId) > 0;
    }

    @Override
    public LocalDateTime latestUrgeTime(Long instanceId) {
        if (instanceId == null) {
            return null;
        }
        FlowRecord record = flowRecordMapper.selectLatestUrge(instanceId);
        return record == null ? null : record.getCreatedTime();
    }

    private String truncate(String opinion) {
        if (opinion == null) {
            return null;
        }
        return opinion.length() > MAX_OPINION ? opinion.substring(0, MAX_OPINION) : opinion;
    }
}
