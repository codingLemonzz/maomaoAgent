package org.dromara.multiagent.domain.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/** 管理员历史会话按用户分组摘要（懒加载第一级）。 */
@Data
public class MaAdminSessionUserGroupVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 所属用户ID */
    private Long userId;

    /** 用户账号 */
    private String userName;

    /** 用户昵称 */
    private String nickName;

    /** 当前检索条件下的会话总数 */
    private Long sessionCount;

    /** 该用户最近活跃时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime lastActiveTime;

    /** 是否因用户信息本身命中搜索词（为 true 时展开加载该用户全部会话，为 false 时透传关键词筛选其会话）。 */
    private Boolean matchedByUser;
}
