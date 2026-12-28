package org.dromara.multiagent.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/** ma_message_feedback AI 回答评价与 Badcase 反馈实体。 */
@Data
@TableName("ma_message_feedback")
public class MaMessageFeedback implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId
    private Long id;

    private Long sessionId;

    private Long messageId;

    private Long userId;

    private Long deptId;

    private String rating;

    private String reasonTags;

    private String comment;

    private String status;

    private String handleNote;

    private Long handledBy;

    private LocalDateTime handledTime;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
