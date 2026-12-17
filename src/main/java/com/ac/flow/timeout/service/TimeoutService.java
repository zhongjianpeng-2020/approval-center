package com.ac.flow.timeout.service;

import com.ac.flow.timeout.dto.TimeoutScanResultVO;

/**
 * 超时提醒与自动动作服务（需求 4.6.5）。
 * 扫描口径：task_status=0、deleted=0、due_time &lt; 当前时间；分批，每批最多 200 条。
 */
public interface TimeoutService {

    /** 执行一轮扫描（定时任务与手工触发共用）。 */
    TimeoutScanResultVO scan();
}
