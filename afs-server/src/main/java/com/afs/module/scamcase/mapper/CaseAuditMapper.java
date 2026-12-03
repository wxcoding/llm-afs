package com.afs.module.scamcase.mapper;

import com.afs.module.scamcase.entity.CaseAudit;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 诈骗案例审核记录 Mapper
 *
 * @author guanwx
 */
@Mapper
public interface CaseAuditMapper extends BaseMapper<CaseAudit> {
}
