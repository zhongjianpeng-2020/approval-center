package com.ac.system.dto;

import java.io.Serializable;

/**
 * 菜单新增（POST /api/v1/menus）与修改（PUT /api/v1/menus/{id}）请求体：
 * {parentId, menuName, menuType, path, perm, icon, sortNo, visible, status}。
 *
 * <p>新增：menuName / menuType 必填；parentId 缺省 0（根）；menuType C 要求 path 非空，
 * F 要求 perm 非空，M 的 path 可选；visible / status 缺省 1；sortNo 缺省 0。</p>
 *
 * <p>修改采用「字段不传（null）= 不改」的部分更新语义；可空字段 path / perm / icon
 * 传 ""（或空白）表示显式清空。</p>
 */
public class MenuSaveReq implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long parentId;
    private String menuName;
    private String menuType;
    private String path;
    private String perm;
    private String icon;
    private Integer sortNo;
    private Integer visible;
    private Integer status;

    public Long getParentId() {
        return parentId;
    }

    public void setParentId(Long parentId) {
        this.parentId = parentId;
    }

    public String getMenuName() {
        return menuName;
    }

    public void setMenuName(String menuName) {
        this.menuName = menuName;
    }

    public String getMenuType() {
        return menuType;
    }

    public void setMenuType(String menuType) {
        this.menuType = menuType;
    }

    public String getPath() {
        return path;
    }

    public void setPath(String path) {
        this.path = path;
    }

    public String getPerm() {
        return perm;
    }

    public void setPerm(String perm) {
        this.perm = perm;
    }

    public String getIcon() {
        return icon;
    }

    public void setIcon(String icon) {
        this.icon = icon;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
    }

    public Integer getVisible() {
        return visible;
    }

    public void setVisible(Integer visible) {
        this.visible = visible;
    }

    public Integer getStatus() {
        return status;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }
}
