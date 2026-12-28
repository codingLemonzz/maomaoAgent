package org.dromara.multiagent.domain.bo;

import lombok.Data;

/** 管理员查询反馈与 Badcase 列表参数。 */
@Data
public class MaFeedbackQueryBo {

    /** UP / DOWN */
    private String rating;

    /** OPEN / RESOLVED / IGNORED */
    private String status;

    /** 原因标签关键字 */
    private String reasonTag;

    /** 指定评价用户 ID */
    private Long userId;

    /** 评价人昵称/账号关键字 */
    private String userKeyword;

    /** 开始日期 yyyy-MM-dd */
    private String beginDate;

    /** 结束日期 yyyy-MM-dd */
    private String endDate;
}
