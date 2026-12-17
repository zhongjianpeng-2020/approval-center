package com.ac.flow.instance.service.impl;

import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;
import com.ac.flow.task.service.impl.BizSeqBlockService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 实例单号号段分配器（P0-2）。
 *
 * <p>每 {@link #STEP} 个号才访问一次数据库（UPDATE + SELECT 走独立短事务，见 {@link BizSeqBlockService}），
 * 号段缓存在进程内存里，用完再取下一段。</p>
 *
 * <ul>
 *   <li>单号格式不变：AP + yyyyMMdd + 6 位流水（跨段递增，段与段之间允许空号）；</li>
 *   <li>进程内号段用原子游标发放，并发下不重复；</li>
 *   <li>重启后内存号段丢失，直接从数据库当前值继续取段，不会重复发号；</li>
 *   <li>业务事务回滚只丢号（空号），不会重复发放号段（见 BizSeqBlockService 的说明）。</li>
 * </ul>
 */
@Component
public class InstanceNoAllocator {

    private static final Logger log = LoggerFactory.getLogger(InstanceNoAllocator.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** 号段步长：一次 DB 往返换 100 个号。 */
    public static final int STEP = 100;

    private final BizSeqBlockService bizSeqBlockService;
    private final ConcurrentHashMap<String, Block> blocks = new ConcurrentHashMap<String, Block>();

    public InstanceNoAllocator(BizSeqBlockService bizSeqBlockService) {
        this.bizSeqBlockService = bizSeqBlockService;
    }

    /** 生成下一个实例单号：AP + yyyyMMdd + 6 位流水。 */
    public String nextInstanceNo() {
        String day = LocalDate.now().format(DAY);
        String key = "instance:" + day;
        long value = nextValue(key);
        return "AP" + day + String.format("%06d", Long.valueOf(value));
    }

    private long nextValue(String key) {
        Block block = blocks.get(key);
        if (block != null) {
            long value = block.poll();
            if (value > 0L) {
                return value;
            }
        }
        // 慢路径：每个 step 个号才进来一次。synchronized 保证同一进程不会并发取段浪费号；
        // 调用方此时尚未持有数据库连接（submit 的第一条语句），因此不会形成「持有连接等连接」的自锁。
        synchronized (this) {
            Block current = blocks.get(key);
            if (current != null) {
                long value = current.poll();
                if (value > 0L) {
                    return value;
                }
            }
            long end = bizSeqBlockService.nextBlock(key, STEP);
            long start = end - (long) STEP + 1L;
            if (start < 1L) {
                start = 1L;
            }
            Block fresh = new Block(start, end);
            blocks.put(key, fresh);
            long value = fresh.poll();
            if (value <= 0L) {
                throw new BizException(ResultCode.INTERNAL_ERROR, "系统内部错误：单号号段分配失败 " + key);
            }
            log.info("[instance] 号段发放 key={} 区间=[{},{}]", key, Long.valueOf(start), Long.valueOf(end));
            return value;
        }
    }

    /** 号段：闭区间 [cursor, max]，原子游标发放。 */
    private static final class Block {

        private final AtomicLong cursor;
        private final long max;

        Block(long start, long max) {
            this.cursor = new AtomicLong(start);
            this.max = max;
        }

        /** 取下一个号；号段用尽返回 -1。 */
        long poll() {
            for (;;) {
                long current = cursor.get();
                if (current > max) {
                    return -1L;
                }
                if (cursor.compareAndSet(current, current + 1L)) {
                    return current;
                }
            }
        }
    }
}
