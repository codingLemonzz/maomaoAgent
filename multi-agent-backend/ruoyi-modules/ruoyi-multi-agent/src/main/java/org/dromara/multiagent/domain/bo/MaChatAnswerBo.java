package org.dromara.multiagent.domain.bo;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/** 用户回复 ask_user_question 交互卡片的请求参数。 */
@Data
public class MaChatAnswerBo implements Serializable {
    @NotNull
    private Long sessionId;

    @NotBlank
    @Size(max = 128)
    private String questionId;

    @Valid
    @Size(max = 10)
    private List<AnswerEntry> answers;

    private Boolean skipped;

    @Data
    public static class AnswerEntry implements Serializable {
        @NotBlank
        @Size(max = 128)
        private String id;

        @Size(max = 50)
        private List<@Size(max = 2000) String> selected;

        @Size(max = 10000)
        private String custom;
    }
}
