package com.company.sdp.module.compliance.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("desensitize_rule")
public class DesensitizeRule {

    @TableId(type = IdType.INPUT)
    private String ruleId;
    private String fieldName;
    private String sensitiveType;
    private String maskRule;
    private String scope;
    /** 规则生效的角色编码数组（JSON）；为空表示对全部非明文角色生效。 */
    private String roleScope;
    /** 字段数据分级：公开/内部/敏感/机密（空值按「内部」处理，保持历史行为）。 */
    private String securityLevel;
    private Integer priority;
    private String status;
    /** 创建人 */
    private String ownerId;
    /** 非表字段：创建人姓名（列表展示用） */
    @TableField(exist = false)
    private String ownerName;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
