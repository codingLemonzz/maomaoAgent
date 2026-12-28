package org.dromara.multiagent.domain;

import lombok.Data;
import com.baomidou.mybatisplus.annotation.*;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ma_agent_publish")
public class MaAgentPublish extends BaseEntity {
    @TableId
    private Long id;
    private Long agentId;
    private String apiKeyHash;
    private String apiKeyPrefix;
    /** 服务端 AES-256-GCM 密文（格式 aesgcm:v1:<iv>:<cipher>），不依赖全局 mybatis-encryptor 开关。 */
    private String apiKeyEnc;
    private String enabled;
    private String protocols;
    private Long runAsUserId;
    private Integer rateLimitRpm;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime expireTime;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;
}
