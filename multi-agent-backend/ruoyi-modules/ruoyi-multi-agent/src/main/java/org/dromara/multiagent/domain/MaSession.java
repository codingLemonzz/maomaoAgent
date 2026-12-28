package org.dromara.multiagent.domain;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.io.Serial;
import java.time.LocalDateTime;

/** ma_session 数据实体。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ma_session")
public class MaSession extends BaseEntity {

    public static final String OPEN_GROUP = "__OPEN_API__";

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键ID */
    @TableId
    private Long id;

    /** 会话唯一标识（透传给 Harness Gateway） */
    private String sessionKey;

    /** 所属员工ID（强隔离主键） */
    private Long userId;

    /** 所属部门ID */
    private Long deptId;

    /** 主脑Agent ID */
    private Long mainAgentId;

    /** 会话标题 */
    private String title;

    /** 绑定的沙箱实例ID */
    private String sandboxId;

    /** 沙箱模式: LOCAL_ISOLATED / DOCKER / K8S */
    private String sandboxMode;

    /** 沙箱状态: IDLE / RUNNING / STOPPED */
    private String sandboxStatus;

    /** 归档的 Harness 事件日志 OSS ID */
    private Long dshLogOssId;

    /** 上下文自动压缩后的结构化交接摘要。 */
    private String compactedSummary;

    /** 已归并至摘要的最后一条消息ID。 */
    private Long compactedUntilMessageId;

    /** 最后活跃时间 */
    private LocalDateTime lastActiveTime;

    /** 删除标志（0正常 1删除） */
    @TableLogic
    private String delFlag;

    /** 虚拟工作区分组名，空串表示未分组。 */
    private String groupName;

    /** 是否置顶：0 否，1 是。 */
    private String pinned;

    /** 无痕会话：1 时不读取或写入个人记忆，默认0。 */
    private String incognito;

}
