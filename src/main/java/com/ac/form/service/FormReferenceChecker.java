package com.ac.form.service;

/**
 * 表单引用检查（form 定义接口、flow.model 提供实现，避免 form 反向依赖 flow.model）。
 */
public interface FormReferenceChecker {

    /** 是否存在引用该 formCode 且已发布（status=1）的流程模型。 */
    boolean isReferencedByPublishedFlow(String formCode);
}
