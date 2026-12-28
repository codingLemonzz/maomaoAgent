package org.dromara.multiagent.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/** AI 回答反馈与 Badcase 展示视图。 */
@Data
public class MaFeedbackVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String id;
    private String sessionId;
    private String sessionTitle;
    private String messageId;
    private String userId;
    private String userName;
    private String nickName;
    private String deptName;
    private String rating;
    private List<String> reasonTags;
    private String comment;
    private String status;
    private String handleNote;
    private String handledBy;
    private String handlerNickName;
    private String handledTime;
    private String userQuestion;
    private String assistantContent;
    private String createTime;
    private String updateTime;
}
