package com.company.sdp.module.m1demand.application;

import com.company.sdp.module.m1demand.api.DemandApi;
import com.company.sdp.module.m1demand.domain.DemandStateMachine;
import com.company.sdp.module.m1demand.entity.CollectDemand;
import com.company.sdp.module.m1demand.entity.DemandSource;
import com.company.sdp.module.m1demand.mapper.DemandMapper;
import com.company.sdp.module.m1demand.mapper.DemandSourceMapper;
import com.company.sdp.module.m1demand.mapper.FieldMappingMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.sdp.common.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class DemandApiImpl implements DemandApi {

    private final DemandMapper demandMapper;
    private final FieldMappingMapper mappingMapper;
    private final DemandSourceMapper demandSourceMapper;

    @Override
    public Snapshot load(String demandId) {
        CollectDemand d = demandMapper.selectById(demandId);
        if (d == null) {
            return null;
        }
        return new Snapshot(d.getDemandId(), d.getDemandName(), d.getStatus(), d.getSourceId(), d.getSourceType(),
                d.getOwnerId(), d.getVersion() == null ? 1 : d.getVersion(), d.getSourceConfig(), d.getResultTableName());
    }

    @Override
    public List<Mapping> mappings(String demandId, int version) {
        return mappingMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.company.sdp.module.m1demand.entity.FieldMapping>()
                        .eq(com.company.sdp.module.m1demand.entity.FieldMapping::getDemandId, demandId)
                        .eq(com.company.sdp.module.m1demand.entity.FieldMapping::getVersion, version)
                        .orderByAsc(com.company.sdp.module.m1demand.entity.FieldMapping::getCreateTime))
                .stream()
                .map(m -> new Mapping(m.getResultField(), m.getSourceField(), m.getDataType(), m.getTransformRule(),
                        m.getValidateRule(), m.getDefaultValue(), m.getIsRequired() != null && m.getIsRequired() == 1,
                        m.getTableKey(), m.getBizMeaning()))
                .toList();
    }

    @Override
    public void bindSource(String demandId, String sourceId, String sourceType) {
        CollectDemand demand = demandMapper.selectById(demandId);
        if (demand == null) {
            throw BizException.notFound("需求不存在：" + demandId);
        }
        if (!DemandStateMachine.DEVELOPING.equals(demand.getStatus())) {
            throw BizException.conflict("仅「开发中」需求可关联数据源，当前：" + demand.getStatus());
        }
        if (demand.getSourceId() != null && !demand.getSourceId().isBlank()) {
            throw BizException.conflict("需求已关联数据源：" + demand.getSourceId());
        }
        demand.setSourceId(sourceId);
        demand.setSourceType(sourceType);
        demand.setStatus(DemandStateMachine.progressStatus(true, demand.getJobId() != null));
        demandMapper.updateById(demand);
        log.info("需求关联数据源 demandId={} sourceId={} status={}", demandId, sourceId, demand.getStatus());
    }

    @Override
    public boolean isSourceBound(String sourceId) {
        if (sourceId == null || sourceId.isBlank()) {
            return false;
        }
        if (demandSourceMapper.selectCount(new LambdaQueryWrapper<DemandSource>()
                .eq(DemandSource::getSourceId, sourceId)) > 0) {
            return true;
        }
        // 兼容回填前历史数据：collect_demand.source_id 仍视为已绑定
        return demandMapper.selectCount(new LambdaQueryWrapper<CollectDemand>()
                .eq(CollectDemand::getSourceId, sourceId)) > 0;
    }

    @Override
    public List<Binding> bindings(String demandId) {
        return demandSourceMapper.selectList(new LambdaQueryWrapper<DemandSource>()
                        .eq(DemandSource::getDemandId, demandId)
                        .orderByAsc(DemandSource::getSortNo)
                        .orderByAsc(DemandSource::getCreateTime)
                        .orderByAsc(DemandSource::getDemandSourceId))
                .stream()
                .map(this::toBinding)
                .toList();
    }

    @Override
    public Binding binding(String demandSourceId) {
        if (demandSourceId == null || demandSourceId.isBlank()) {
            return null;
        }
        DemandSource ds = demandSourceMapper.selectById(demandSourceId);
        return ds == null ? null : toBinding(ds);
    }

    private Binding toBinding(DemandSource ds) {
        return new Binding(ds.getDemandSourceId(), ds.getDemandId(), ds.getSourceId(), ds.getSourceKey(),
                ds.getSourceConfig(), ds.getSortNo(), ds.getStatus());
    }
}
