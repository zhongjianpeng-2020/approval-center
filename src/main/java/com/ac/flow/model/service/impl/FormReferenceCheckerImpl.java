package com.ac.flow.model.service.impl;

import com.ac.form.service.FormReferenceChecker;
import com.ac.flow.model.mapper.FlowModelMapper;
import org.springframework.stereotype.Service;

/**
 * 表单引用检查实现：查 flow_model 中已发布且绑定该 formCode 的记录。
 */
@Service
public class FormReferenceCheckerImpl implements FormReferenceChecker {

    private final FlowModelMapper flowModelMapper;

    public FormReferenceCheckerImpl(FlowModelMapper flowModelMapper) {
        this.flowModelMapper = flowModelMapper;
    }

    @Override
    public boolean isReferencedByPublishedFlow(String formCode) {
        if (formCode == null || formCode.trim().isEmpty()) {
            return false;
        }
        return flowModelMapper.countByFormCodeAndStatus(formCode.trim(), Integer.valueOf(1)) > 0;
    }
}
