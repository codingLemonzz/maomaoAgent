package org.dromara.multiagent.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/** 企业内只读分享记录视图。 */
@Data
public class MaSessionShareVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String id;
    private String shareToken;
    private String sessionId;
    private String title;
    private String expireTime;
    private boolean revoked;
    private boolean expired;
    private int viewCount;
    private String createTime;
}
