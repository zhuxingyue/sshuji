package com.company.sdp.module.m3auth.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.common.ErrorCode;
import com.company.sdp.common.Ids;
import com.company.sdp.module.m3auth.entity.ApprovalFlow;
import com.company.sdp.module.m3auth.entity.ApprovalRecord;
import com.company.sdp.module.m3auth.entity.SysUser;
import com.company.sdp.module.m3auth.mapper.ApprovalFlowMapper;
import com.company.sdp.module.m3auth.mapper.ApprovalRecordMapper;
import com.company.sdp.module.m3auth.mapper.UserMapper;
import com.company.sdp.security.SecurityUtils;
import com.company.sdp.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * M3：认证与 RBAC。密码 BCrypt；JWT 由 security.JwtService 签发。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthAppService {

    private final UserMapper userMapper;
    private final ApprovalFlowMapper approvalFlowMapper;
    private final ApprovalRecordMapper approvalRecordMapper;
    private final org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;

    public UserPrincipal authenticate(String username, String password) {
        SysUser user = userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, username)
                .eq(SysUser::getIsDeleted, 0)
                .last("limit 1"));
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号或密码错误");
        }
        if (!"启用".equals(user.getStatus())) {
            throw new BizException(ErrorCode.FORBIDDEN, "账号已停用，请联系管理员");
        }
        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            userMapper.updateById(failCount(user));
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号或密码错误");
        }
        SysUser update = new SysUser();
        update.setUserId(user.getUserId());
        update.setLastLoginTime(LocalDateTime.now());
        update.setPwdFailCount(0);
        userMapper.updateById(update);
        return toPrincipal(user);
    }

    public UserPrincipal toPrincipal(SysUser user) {
        Set<String> roles = new LinkedHashSet<>(userMapper.selectRoleCodes(user.getUserId()));
        Set<String> perms = new LinkedHashSet<>(userMapper.selectPermCodes(user.getUserId()));
        return new UserPrincipal(user.getUserId(), user.getUsername(), user.getRealName(), roles, perms);
    }

    public UserPrincipal loadPrincipal(String userId) {
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return toPrincipal(user);
    }

    public List<SysUser> listUsers() {
        return userMapper.selectList(new LambdaQueryWrapper<SysUser>().eq(SysUser::getIsDeleted, 0)
                .orderByAsc(SysUser::getUsername));
    }

    /**
     * FR-11：审批通过判定（进程内接口语义，供 M1/M6 调用）。
     * MVP 以 approval_record 的最新一条记录为准；无记录视为未审批。
     */
    public boolean isApproved(String bizType, String bizId) {
        ApprovalRecord last = approvalRecordMapper.selectOne(new LambdaQueryWrapper<ApprovalRecord>()
                .eq(ApprovalRecord::getBizType, bizType)
                .eq(ApprovalRecord::getBizId, bizId)
                .orderByDesc(ApprovalRecord::getOpTime)
                .last("limit 1"));
        return last != null && "通过".equals(last.getAction());
    }

    public ApprovalRecord record(String bizType, String bizId, String action, String opinion, boolean highRisk) {
        ApprovalFlow flow = approvalFlowMapper.selectOne(new LambdaQueryWrapper<ApprovalFlow>()
                .eq(ApprovalFlow::getBizType, bizType).eq(ApprovalFlow::getStatus, "启用").last("limit 1"));
        if (flow == null) {
            throw BizException.conflict("未配置 " + bizType + " 审批流");
        }
        UserPrincipal approver = SecurityUtils.current();
        ApprovalRecord r = new ApprovalRecord();
        r.setRecordId(Ids.id("A"));
        r.setFlowId(flow.getFlowId());
        r.setBizType(bizType);
        r.setBizId(bizId);
        r.setNode("FIRST");
        r.setApproverId(approver.getUserId());
        r.setApproverName(approver.getRealName());
        r.setAction(action);
        r.setOpinion(opinion);
        r.setHighRiskConfirm(highRisk ? 1 : 0);
        r.setOpTime(LocalDateTime.now());
        approvalRecordMapper.insert(r);
        return r;
    }

    public List<ApprovalRecord> records(String bizType, String bizId) {
        return approvalRecordMapper.selectList(new LambdaQueryWrapper<ApprovalRecord>()
                .eq(ApprovalRecord::getBizType, bizType)
                .eq(bizId != null, ApprovalRecord::getBizId, bizId)
                .orderByDesc(ApprovalRecord::getOpTime)
                .last("limit 200"));
    }

    private SysUser failCount(SysUser user) {
        SysUser u = new SysUser();
        u.setUserId(user.getUserId());
        u.setPwdFailCount((user.getPwdFailCount() == null ? 0 : user.getPwdFailCount()) + 1);
        return u;
    }
}
