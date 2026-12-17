package com.ac.system.dto;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 用户新增（第 7 号）/ 修改（第 8 号）请求。
 * 新增：username + password + realName 必填；修改：username 不可改、password 不经此接口。
 */
public class UserSaveReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private String username;
    private String password;
    private String realName;
    private String userNo;
    private Long deptId;
    private String phone;
    private String email;
    private Long leaderId;
    private Integer status;
    private List<Long> roleIds = new ArrayList<Long>();
    private String remark;

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getRealName() {
        return realName;
    }

    public void setRealName(String realName) {
        this.realName = realName;
    }

    public String getUserNo() {
        return userNo;
    }

    public void setUserNo(String userNo) {
        this.userNo = userNo;
    }

    public Long getDeptId() {
        return deptId;
    }

    public void setDeptId(Long deptId) {
        this.deptId = deptId;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public Long getLeaderId() {
        return leaderId;
    }

    public void setLeaderId(Long leaderId) {
        this.leaderId = leaderId;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public List<Long> getRoleIds() {
        return roleIds;
    }

    public void setRoleIds(List<Long> roleIds) {
        this.roleIds = roleIds;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }
}
