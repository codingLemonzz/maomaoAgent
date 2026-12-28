package org.dromara.multiagent.service;

import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.multiagent.domain.bo.MaFeedbackHandleBo;
import org.dromara.multiagent.domain.bo.MaFeedbackQueryBo;
import org.dromara.multiagent.domain.bo.MaFeedbackSubmitBo;
import org.dromara.multiagent.domain.vo.MaFeedbackStatsVo;
import org.dromara.multiagent.domain.vo.MaFeedbackVo;

import java.util.List;

/** AI 回答点赞/点踩与 Badcase 闭环服务。 */
public interface IMaFeedbackService {

    /** 员工提交、修改或取消单条助手消息评价。 */
    MaFeedbackVo submit(MaFeedbackSubmitBo bo);

    /** 查询员工本人会话下已提交的评价列表。 */
    List<MaFeedbackVo> listBySession(Long sessionId);

    /** 管理员查询反馈与 Badcase 汇总指标。 */
    MaFeedbackStatsVo queryStats(MaFeedbackQueryBo query);

    /** 管理员分页查询反馈与 Badcase 列表。 */
    PageResult<MaFeedbackVo> queryPageList(MaFeedbackQueryBo query, PageQuery pageQuery);

    /** 管理员处理单条反馈（标记已解决/已忽略并填写备注）。 */
    MaFeedbackVo handle(Long id, MaFeedbackHandleBo bo);
}
