package com.company.sdp.security;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.module.m1demand.entity.CollectDemand;
import com.company.sdp.module.m1demand.mapper.DemandMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Set;

/**
 * 迭代二：数据权限下沉（行级数据范围）。
 * 规则：
 * - 未登录（后台任务/内部调用）与管理者（ROLE_ADMIN）不受限制；
 * - 仅具备需求提交者角色（ROLE_SUBMITTER）的账号，只能访问本人创建（owner_id = 当前用户）的需求及其结果；
 * - 采集执行者 / 审核者 / 数据治理者等跨需求协作角色可查看全部需求结果（字段级脱敏仍由 MaskingService 控制）。
 */
@Service
@RequiredArgsConstructor
public class DataScopeService {

    private static final Set<String> CROSS_DEMAND_ROLES = Set.of(
            "ROLE_ADMIN", "ROLE_EXECUTOR", "ROLE_AUDITOR", "ROLE_COMPLIANCE");

    private final DemandMapper demandMapper;

    /** 当前请求是否受 owner_id 行级范围限制。 */
    public boolean isRestricted() {
        UserPrincipal p = SecurityUtils.currentOrNull();
        if (p == null) {
            return false;
        }
        Set<String> roles = p.getRoles();
        if (roles == null || roles.isEmpty()) {
            return true;
        }
        for (String role : CROSS_DEMAND_ROLES) {
            if (roles.contains(role)) {
                return false;
            }
        }
        return true;
    }

    public boolean canReadOwner(String ownerId) {
        if (!isRestricted()) {
            return true;
        }
        UserPrincipal p = SecurityUtils.currentOrNull();
        return p != null && StringUtils.hasText(ownerId) && ownerId.equals(p.getUserId());
    }

    public boolean canReadDemand(String demandId) {
        if (!isRestricted()) {
            return true;
        }
        if (!StringUtils.hasText(demandId)) {
            return false;
        }
        CollectDemand demand = demandMapper.selectById(demandId);
        return demand != null && canReadOwner(demand.getOwnerId());
    }

    public void assertCanReadDemand(String demandId) {
        if (isRestricted() && !canReadDemand(demandId)) {
            throw BizException.forbidden("无权查看该需求的数据：仅可访问本人创建的需求");
        }
    }

    /** 当前用户可见需求 ID 集合：不受限时返回 null（表示全部可见）。 */
    public Set<String> visibleDemandIds() {
        if (!isRestricted()) {
            return null;
        }
        UserPrincipal p = SecurityUtils.currentOrNull();
        if (p == null) {
            return Set.of();
        }
        return demandMapper.selectList(new LambdaQueryWrapper<CollectDemand>()
                        .select(CollectDemand::getDemandId)
                        .eq(CollectDemand::getOwnerId, p.getUserId()))
                .stream().map(CollectDemand::getDemandId).collect(java.util.stream.Collectors.toSet());
    }
}
