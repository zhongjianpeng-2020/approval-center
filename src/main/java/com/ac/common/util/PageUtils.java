package com.ac.common.util;

import com.ac.common.web.PageResult;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import java.util.function.Function;

/**
 * 分页工具：pageNum 从 1 开始，pageSize 默认 10、最大 100（PLAN 3.1）。
 */
public final class PageUtils {

    public static final long DEFAULT_PAGE_NUM = 1L;
    public static final long DEFAULT_PAGE_SIZE = 10L;
    public static final long MAX_PAGE_SIZE = 100L;

    private PageUtils() {
    }

    public static <T> Page<T> page(Long pageNum, Long pageSize) {
        long pn = (pageNum == null || pageNum.longValue() <= 0L) ? DEFAULT_PAGE_NUM : pageNum.longValue();
        long ps = (pageSize == null || pageSize.longValue() <= 0L) ? DEFAULT_PAGE_SIZE : pageSize.longValue();
        if (ps > MAX_PAGE_SIZE) {
            ps = MAX_PAGE_SIZE;
        }
        return new Page<T>(pn, ps);
    }

    public static <T> PageResult<T> toResult(IPage<T> page) {
        return new PageResult<T>(page.getRecords(), page.getTotal(), page.getCurrent(), page.getSize());
    }

    public static <E, V> PageResult<V> toResult(IPage<E> page, Function<E, V> converter) {
        return new PageResult<V>(mapList(page.getRecords(), converter), page.getTotal(), page.getCurrent(), page.getSize());
    }

    public static <E, V> java.util.List<V> mapList(java.util.List<E> source, Function<E, V> converter) {
        java.util.List<V> target = new java.util.ArrayList<V>();
        if (source == null) {
            return target;
        }
        for (E item : source) {
            target.add(converter.apply(item));
        }
        return target;
    }
}
