package com.company.sdp.bootstrap;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.sdp.common.Ids;
import com.company.sdp.module.m1demand.domain.DemandStateMachine;
import com.company.sdp.module.m1demand.entity.CollectDemand;
import com.company.sdp.module.m1demand.entity.FieldMapping;
import com.company.sdp.module.m1demand.mapper.DemandMapper;
import com.company.sdp.module.m1demand.mapper.FieldMappingMapper;
import com.company.sdp.module.m2source.entity.DataSourceEntity;
import com.company.sdp.module.m2source.infrastructure.CredentialCipher;
import com.company.sdp.module.m2source.mapper.SourceMapper;
import com.company.sdp.module.m3auth.entity.SysUser;
import com.company.sdp.module.m3auth.entity.SysUserRole;
import com.company.sdp.module.m3auth.mapper.UserMapper;
import com.company.sdp.module.m3auth.mapper.UserRoleMapper;
import com.company.sdp.module.m8schedule.entity.CollectJob;
import com.company.sdp.module.m8schedule.mapper.JobMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 首次启动初始化：内置账号（BCrypt 动态生成） + 演示数据源/需求/任务。
 * 幂等：账号按用户名、演示数据按固定 ID 判断，重复启动不重复写入。
 * 演示数据可通过 sdp.bootstrap.seed-demo / SDP_SEED_DEMO 开关控制（生产环境建议置 false）。
 * 演示数据源连接信息复用应用自身数据源配置，不在代码中写死地址与凭据。
 */
@Slf4j
@Order(1)
@Component
@RequiredArgsConstructor
public class BootstrapRunner implements ApplicationRunner {

    private static final String DEMO_SOURCE_ID = "SRC_DEMO_DB01";
    private static final String DEMO_DEMAND_ID = "DM_DEMO_DB01";
    private static final String DEMO_PENDING_ID = "DM_DEMO_PENDING";
    private static final String DEMO_JOB_ID = "JB_DEMO_DB01";

    private final UserMapper userMapper;
    private final UserRoleMapper userRoleMapper;
    private final PasswordEncoder passwordEncoder;
    private final SourceMapper sourceMapper;
    private final DemandMapper demandMapper;
    private final FieldMappingMapper mappingMapper;
    private final JobMapper jobMapper;
    private final CredentialCipher cipher;
    private final ObjectMapper objectMapper;

    @Value("${spring.datasource.url}")
    private String bizJdbcUrl;
    @Value("${spring.datasource.username}")
    private String bizDbUser;
    @Value("${spring.datasource.password:}")
    private String bizDbPassword;
    @Value("${sdp.bootstrap.seed-demo:true}")
    private boolean seedDemoEnabled;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        try {
            seedUsers();
            if (seedDemoEnabled) {
                seedDemo();
            } else {
                log.info("演示数据初始化已关闭（sdp.bootstrap.seed-demo=false）");
            }
        } catch (Exception e) {
            log.error("初始化内置账号/演示数据失败", e);
        }
    }

    private void seedUsers() {
        createUser("U_ADMIN", "admin", "admin123", "张管理", "平台运营部", "r_admin");
        createUser("U_ANALYST", "analyst", "analyst123", "李分析", "业务分析部", "r_submitter");
        createUser("U_AUDITOR", "auditor", "auditor123", "王审核", "数据治理部", "r_auditor");
        createUser("U_EXECUTOR", "executor", "executor123", "赵执行", "数据平台部", "r_executor");
        createUser("U_COMPLIANCE", "compliance", "compliance123", "陈合规", "合规风控部", "r_compliance");
    }

    private void createUser(String userId, String username, String password, String realName,
                            String dept, String roleId) {
        Long exists = userMapper.selectCount(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, username));
        if (exists != null && exists > 0) {
            return;
        }
        SysUser user = new SysUser();
        user.setUserId(userId);
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setRealName(realName);
        user.setDept(dept);
        user.setStatus("启用");
        user.setPwdFailCount(0);
        user.setIsDeleted(0);
        user.setCreateTime(LocalDateTime.now());
        user.setUpdateTime(LocalDateTime.now());
        userMapper.insert(user);
        SysUserRole ur = new SysUserRole();
        ur.setUserId(userId);
        ur.setRoleId(roleId);
        ur.setGrantTime(LocalDateTime.now());
        userRoleMapper.insert(ur);
        log.info("内置账号已创建：{}（请首次登录后立即修改初始密码）", username);
    }

    private void seedDemo() {
        if (sourceMapper.selectById(DEMO_SOURCE_ID) == null) {
            DataSourceEntity source = new DataSourceEntity();
            source.setSourceId(DEMO_SOURCE_ID);
            source.setSourceName("演示数据源·平台角色表");
            source.setSourceType("DB");
            source.setConnConfig(writeJson(demoConnConfig()));
            source.setAuthBasis("自有系统");
            source.setRateLimit(5);
            source.setMinInterval(3);
            source.setHealthStatus("未知");
            source.setOwnerId("U_ADMIN");
            source.setStatus("启用");
            source.setCreateTime(LocalDateTime.now());
            source.setUpdateTime(LocalDateTime.now());
            source.setIsDeleted(0);
            sourceMapper.insert(source);
            log.info("演示数据源已创建：{}", DEMO_SOURCE_ID);
        }

        if (demandMapper.selectById(DEMO_DEMAND_ID) == null) {
            insertDemand(DEMO_DEMAND_ID, "演示·平台角色清单采集", DemandStateMachine.DONE, "U_ADMIN",
                    List.of(field("roleCode", "roleCode", "字符串", true),
                            field("roleName", "roleName", "字符串", true),
                            field("createTime", "createTime", "字符串", false)));
            log.info("演示需求（已完成）已创建：{}", DEMO_DEMAND_ID);
        }

        if (demandMapper.selectById(DEMO_PENDING_ID) == null) {
            insertDemand(DEMO_PENDING_ID, "演示·角色变更明细（待审批）", DemandStateMachine.PENDING, "U_ANALYST",
                    List.of(field("roleCode", "roleCode", "字符串", true),
                            field("roleName", "roleName", "字符串", true)));
            log.info("演示需求（待审核）已创建：{}", DEMO_PENDING_ID);
        }

        if (jobMapper.selectById(DEMO_JOB_ID) == null) {
            CollectJob job = new CollectJob();
            job.setJobId(DEMO_JOB_ID);
            job.setDemandId(DEMO_DEMAND_ID);
            job.setSourceId(DEMO_SOURCE_ID);
            job.setOwnerId("U_ADMIN");
            job.setJobName("演示·角色清单每 5 分钟采集");
            job.setCronExpr("0 0/5 * * * ?");
            job.setDependsOn("[]");
            job.setConcurrency(1);
            job.setJobStatus("启用");
            job.setRetryTimes(2);
            job.setRetryInterval(30);
            job.setTimeout(120);
            job.setExecTypeDefault("manual");
            job.setCreateTime(LocalDateTime.now());
            job.setUpdateTime(LocalDateTime.now());
            job.setIsDeleted(0);
            jobMapper.insert(job);
            log.info("演示任务已创建：{}", DEMO_JOB_ID);
        }
    }

    private void insertDemand(String demandId, String name, String status, String ownerId,
                              List<Map<String, Object>> fields) {
        CollectDemand demand = new CollectDemand();
        demand.setDemandId(demandId);
        demand.setDemandName(name);
        demand.setSourceId(DEMO_SOURCE_ID);
        demand.setSourceType("DB");
        demand.setSourceConfig(writeJson(demoDemandConfig()));
        demand.setFieldList(writeJson(fields));
        demand.setPriority(3);
        demand.setOwnerId(ownerId);
        demand.setStatus(status);
        demand.setAuthBasis("自有系统");
        demand.setRemark("启动时自动创建的演示需求，可在需求管理中编辑或归档");
        demand.setVersion(1);
        demand.setIsDeleted(0);
        demandMapper.insert(demand);

        int version = 1;
        for (Map<String, Object> f : fields) {
            FieldMapping m = new FieldMapping();
            m.setMappingId(Ids.mappingId());
            m.setDemandId(demandId);
            m.setVersion(version);
            m.setResultField(String.valueOf(f.get("resultField")));
            m.setSourceField(String.valueOf(f.get("sourceField")));
            m.setDataType(String.valueOf(f.get("dataType")));
            m.setIsRequired(Boolean.TRUE.equals(f.get("isRequired")) ? 1 : 0);
            m.setCreateTime(LocalDateTime.now());
            m.setUpdateTime(LocalDateTime.now());
            mappingMapper.insert(m);
        }
    }

    private Map<String, Object> field(String resultField, String sourceField, String dataType, boolean required) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("resultField", resultField);
        m.put("sourceField", sourceField);
        m.put("dataType", dataType);
        m.put("isRequired", required);
        return m;
    }

    private Map<String, Object> demoConnConfig() {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("url", bizJdbcUrl);
        c.put("username", bizDbUser);
        c.put("password", cipher.encrypt(bizDbPassword));
        c.put("sql", "SELECT role_id AS roleId, role_code AS roleCode, role_name AS roleName, "
                + "DATE_FORMAT(create_time, '%Y-%m-%d %H:%i:%s') AS createTime FROM sys_role");
        c.put("watermarkField", "roleCode");
        return c;
    }

    private Map<String, Object> demoDemandConfig() {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("watermarkField", "roleCode");
        c.put("maxRows", 100);
        return c;
    }

    private String writeJson(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException("演示数据序列化失败", e);
        }
    }
}
