package org.dromara.multiagent.domain.bo;

import lombok.Data;

import java.io.Serializable;

/** Token 消耗统计查询参数。 */
@Data
public class MaUsageQueryBo implements Serializable {

    /** 开始日期（yyyy-MM-dd） */
    private String beginDate;

    /** 结束日期（yyyy-MM-dd） */
    private String endDate;

    /** 部门ID（-1 表示未分配部门） */
    private Long deptId;

    /** 部门名称关键词 */
    private String deptKeyword;

    /** 指定用户ID */
    private Long userId;

    /** 用户昵称/账号关键词 */
    private String userKeyword;

    /** 模型编码 */
    private String modelCode;

    /** 轮次状态 */
    private String status;

    /** 排序字段：totalTokens / estimatedCost / requestCount */
    private String orderBy;
}
