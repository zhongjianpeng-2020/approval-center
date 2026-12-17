package com.ac.flow.engine;

import lombok.Data;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/** 审批人规则（PLAN 2.6 / 5.3）：ruleType + values。 */
@Data
public class ApproverRule implements Serializable {

    private static final long serialVersionUID = 1L;

    /** USER / ROLE / DEPT_LEADER / INITIATOR / LEADER_LEVEL / DEPT_MEMBER / SELF_SELECT / FORM_FIELD。 */
    private String ruleType;

    private List<String> values = new ArrayList<String>();
}
