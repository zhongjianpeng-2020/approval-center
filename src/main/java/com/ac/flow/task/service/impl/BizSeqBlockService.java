package com.ac.flow.task.service.impl;

import com.ac.common.web.BizException;
import com.ac.common.web.ResultCode;
import com.ac.flow.task.mapper.BizSeqMapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 单号号段取号（P0-2）。
 *
 * <p>一次 {@code UPDATE biz_seq SET seq_value = seq_value + step} 把序号推进一整段，并<b>立即在独立事务里提交</b>。</p>
 *
 * <p>REQUIRES_NEW 是这里的关键：</p>
 * <ol>
 *   <li>行锁只持有「UPDATE + SELECT」这两条语句的时间，不再随调用方的业务事务一直持有到 commit——
 *       发起审批的整个事务期间原本都在持有 biz_seq 的行锁，这是写并发 50 时出现 H2 锁超时（50000）的根因；</li>
 *   <li>计数一旦提交就不会随业务事务回滚，因此业务回滚只会造成空号（单号允许跨段有空号），
 *       不会出现「号段被二次发放 → 单号重复」的情况。</li>
 * </ol>
 *
 * <p>调用方保证：本方法在业务事务真正取到数据库连接之前调用（见 InstanceNoAllocator 与 submit 的注释），
 * 因此不会出现「持有连接等连接」的池内自锁。</p>
 */
@Service
public class BizSeqBlockService {

    private final BizSeqMapper bizSeqMapper;

    public BizSeqBlockService(BizSeqMapper bizSeqMapper) {
        this.bizSeqMapper = bizSeqMapper;
    }

    /**
     * 取一个长度为 step 的号段，返回该号段的<b>末号</b>（seq_value 的新值）。
     *
     * @param seqKey 序列键，如 instance:20261214
     * @param step   步长
     * @return 号段末号（调用方据此按 step 折算起点）
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public long nextBlock(String seqKey, int step) {
        int updated = bizSeqMapper.incrementBy(seqKey, step);
        if (updated == 0) {
            // 首次建号：直接写入一段（step），避免与号段分配器的起点计算错位
            try {
                bizSeqMapper.insertSeqWithValue(IdWorker.getId(), seqKey, step);
            } catch (DuplicateKeyException e) {
                // 并发建号：另一线程已插入，退化为自增
                bizSeqMapper.incrementBy(seqKey, step);
            }
        }
        Long value = bizSeqMapper.selectValue(seqKey);
        if (value == null || value.longValue() <= 0L) {
            throw new BizException(ResultCode.INTERNAL_ERROR, "系统内部错误：单号号段分配失败 " + seqKey);
        }
        return value.longValue();
    }
}
