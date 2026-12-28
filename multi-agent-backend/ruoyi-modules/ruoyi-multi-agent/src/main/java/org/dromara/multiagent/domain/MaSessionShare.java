package org.dromara.multiagent.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/** ma_session_share 企业内会话只读分享实体。 */
@Data
@TableName("ma_session_share")
public class MaSessionShare implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId
    private Long id;

    private String shareToken;

    private Long sessionId;

    private Long ownerUserId;

    private String title;

    private LocalDateTime expireTime;

    private String revoked;

    private Integer viewCount;

    private LocalDateTime createTime;
}
