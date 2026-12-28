package org.dromara.multiagent.domain.bo;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;

/** 管理员历史会话查询参数。 */
@Data
public class MaAdminSessionQueryBo implements Serializable {

    /** 会话标题、会话标识或消息正文关键词。 */
    @Size(max = 200)
    private String keyword;

    /** 精确所属用户ID（供按用户懒加载分页使用）。 */
    private Long userId;

    /** 用户ID、账号或昵称关键词。 */
    @Size(max = 100)
    private String userKeyword;

    /** 主脑Agent ID。 */
    private Long mainAgentId;

    /** 沙箱状态: IDLE / RUNNING / STOPPED。 */
    @Pattern(regexp = "IDLE|RUNNING|STOPPED")
    private String sandboxStatus;

    /** 是否无痕会话: 0 / 1。 */
    @Pattern(regexp = "0|1")
    private String incognito;

    /** 最近活跃开始时间（yyyy-MM-dd 或 yyyy-MM-dd HH:mm:ss）。 */
    @Size(max = 32)
    private String beginTime;

    /** 最近活跃结束时间（yyyy-MM-dd 或 yyyy-MM-dd HH:mm:ss）。 */
    @Size(max = 32)
    private String endTime;
}
