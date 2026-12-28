package org.dromara.multiagent.domain;

import lombok.Data;
import com.baomidou.mybatisplus.annotation.*;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ma_default_main_agent")
public class MaDefaultMainAgent extends BaseEntity {
    @TableId
    private Long id;
    private String targetType;
    private Long targetId;
    private Long agentId;
    private Integer priority;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;
}
