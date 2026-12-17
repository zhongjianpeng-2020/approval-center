package com.ac.flow.model.service;

import com.ac.common.web.PageResult;
import com.ac.flow.engine.FlowDsl;
import com.ac.flow.model.dto.FlowModelSaveReq;
import com.ac.flow.model.dto.FlowFormSchemaVO;
import com.ac.flow.model.dto.FlowModelVO;
import com.ac.flow.model.dto.FlowQuery;
import com.ac.flow.model.dto.FlowStartableVO;
import com.ac.flow.model.dto.FlowVersionCompareVO;
import com.ac.flow.model.dto.FlowVersionDetailVO;
import com.ac.flow.model.dto.FlowVersionItemVO;
import com.ac.flow.model.entity.FlowModel;

import java.util.List;

/**
 * 流程模型服务（PLAN 3.3 第 20-26 号）。
 */
public interface FlowModelService {

    PageResult<FlowModelVO> page(FlowQuery query);

    FlowModelVO detail(Long id);

    Long create(FlowModelSaveReq req);

    void update(Long id, FlowModelSaveReq req);

    /** 发布：按 PLAN 5.7 做 9 项静态校验，失败 61008，成功 version_no+1 且 status=1。 */
    void publish(Long id);

    /** 停用：status=2，从可发起列表消失。 */
    void disable(Long id);

    /** 可发起流程：只返回 status=1。 */
    List<FlowStartableVO> listStartable();

    /** 运行期按编码取流程（含已停用，保证在途实例可继续流转）。 */
    FlowModel getByCode(String flowCode);

    /** 发起时按编码取已发布流程；未发布/不存在返回 null（调用方转 61001）。 */
    FlowModel getPublishedByCode(String flowCode);

    /**
     * 发起页表单契约（登录即可读，不给 EMPLOYEE 放开 form:def:list）：
     * 取流程绑定的已发布表单 schema；流程或表单不可用抛 61001。
     */
    FlowFormSchemaVO formSchema(String flowCode);

    /** 版本列表（按 versionNo 倒序）；current=true 当 versionNo == flow_model.version_no。 */
    List<FlowVersionItemVO> versions(Long id);

    /** 指定版本快照详情；版本不存在 40400。 */
    FlowVersionDetailVO versionDetail(Long id, Integer versionNo);

    /** 两版快照对比（节点/连线/元数据）；版本不存在 40400。 */
    FlowVersionCompareVO compareVersions(Long id, Integer fromVersion, Integer toVersion);

    /** 回滚：用指定版本快照覆盖 flow_model，status=0（草稿），version_no 不变；目标为当前已发布版本时 40001。 */
    void rollback(Long id, Integer versionNo);

    /**
     * 在途实例按 flowCode + flowVersion 加载 DSL：优先 flow_model_version 快照，
     * 取不到（老数据/未回填）回退 flow_model 当前 node_json。模型不存在抛 61007。
     */
    FlowDsl getDslForInstance(String flowCode, Integer versionNo);
}
