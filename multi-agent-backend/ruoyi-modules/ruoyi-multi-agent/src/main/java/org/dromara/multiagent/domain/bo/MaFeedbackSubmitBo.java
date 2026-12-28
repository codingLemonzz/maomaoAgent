package org.dromara.multiagent.domain.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/** 员工提交 AI 回答评价参数。 */
@Data
public class MaFeedbackSubmitBo {

    @NotNull(message = "消息ID不能为空")
    private Long messageId;

    /** UP=点赞 / DOWN=点踩 / NONE=取消评价 */
    @NotBlank(message = "评价类型不能为空")
    private String rating;

    /** 点踩原因标签（如 事实错误/格式问题/回答冗长/工具调用失败/未理解意图） */
    private List<String> reasonTags;

    @Size(max = 1000, message = "补充说明最长 1000 字符")
    private String comment;
}
