package org.dromara.multiagent.domain.vo;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 管理员视角的历史会话列表项视图。 */
@Data
public class MaAdminSessionVo implements Serializable {

    private Long id;
    private String sessionKey;
    private Long userId;
    private String userName;
    private String nickName;
    private Long deptId;
    private Long mainAgentId;
    private String mainAgentName;
    private String title;
    private String groupName;
    private String incognito;
    private String sandboxStatus;
    private Long messageCount;
    private Long promptTokens;
    private Long completionTokens;
    private Long totalTokens;
    private LocalDateTime lastActiveTime;
    private LocalDateTime createTime;
}
