package com.ac.flow.delegate;

import com.ac.common.directory.UserRef;

/**
 * 委托命中结果：assignee 为实际落库的处理人（受托人），original 为原处理人。
 * 未命中委托时调用方拿到 null，按正常处理人建任务。
 */
public class DelegateTarget {

    private final UserRef assignee;

    private final UserRef original;

    public DelegateTarget(UserRef assignee, UserRef original) {
        this.assignee = assignee;
        this.original = original;
    }

    public UserRef getAssignee() {
        return assignee;
    }

    public UserRef getOriginal() {
        return original;
    }
}
