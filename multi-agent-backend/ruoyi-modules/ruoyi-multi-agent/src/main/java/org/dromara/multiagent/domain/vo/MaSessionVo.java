package org.dromara.multiagent.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaSession;

import java.io.Serializable;
import java.time.LocalDateTime;

/** ma_session 响应视图。 */
@Data
@AutoMapper(target = MaSession.class)
public class MaSessionVo implements Serializable {

    /** 主键ID */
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

    /** 最后活跃时间 */
    private LocalDateTime lastActiveTime;

    /** 创建部门 */
    private Long createDept;

    /** 创建者 */
    private Long createBy;

    /** 创建时间 */
    private LocalDateTime createTime;

    /** 更新者 */
    private Long updateBy;

    /** 更新时间 */
    private LocalDateTime updateTime;

    /** 虚拟工作区分组名，空串表示未分组。 */
    private String groupName;

    /** 是否置顶：0 否，1 是。 */
    private String pinned;

    /** 无痕会话：1 时不读取或写入个人记忆，默认0。 */
    private String incognito;

}
