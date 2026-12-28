package org.dromara.multiagent.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.web.core.BaseController;
import org.dromara.multiagent.domain.bo.MaFeedbackHandleBo;
import org.dromara.multiagent.domain.bo.MaFeedbackQueryBo;
import org.dromara.multiagent.domain.bo.MaFeedbackSubmitBo;
import org.dromara.multiagent.domain.vo.MaFeedbackStatsVo;
import org.dromara.multiagent.domain.vo.MaFeedbackVo;
import org.dromara.multiagent.service.IMaFeedbackService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** AI 回答评价（👍/👎）与管理员 Badcase 收集闭环接口。 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/multiAgent/feedback")
public class MaFeedbackController extends BaseController {

    private final IMaFeedbackService feedbackService;

    /** 员工提交、更新或取消单条 AI 回答的评价。 */
    @SaCheckLogin
    @PostMapping
    public R<MaFeedbackVo> submit(@Valid @RequestBody MaFeedbackSubmitBo bo) {
        return R.ok(feedbackService.submit(bo));
    }

    /** 查询本人指定会话下的历史评价记录。 */
    @SaCheckLogin
    @GetMapping("/session/{sessionId}")
    public R<List<MaFeedbackVo>> listBySession(@NotNull @PathVariable Long sessionId) {
        return R.ok(feedbackService.listBySession(sessionId));
    }

    /** 管理员查询反馈统计 KPI 与高频 Badcase 标签。 */
    @SaCheckPermission(value = {"multiAgent:feedback:list", "multiAgent:feedback:query"}, mode = SaMode.OR)
    @GetMapping("/stats")
    public R<MaFeedbackStatsVo> stats(MaFeedbackQueryBo query) {
        return R.ok(feedbackService.queryStats(query));
    }

    /** 管理员分页查询员工反馈与 Badcase 列表。 */
    @SaCheckPermission(value = {"multiAgent:feedback:list", "multiAgent:feedback:query"}, mode = SaMode.OR)
    @GetMapping("/list")
    public R<PageResult<MaFeedbackVo>> list(MaFeedbackQueryBo query, PageQuery pageQuery) {
        return R.ok(feedbackService.queryPageList(query, pageQuery));
    }

    /** 管理员更新 Badcase 处理状态与备注。 */
    @SaCheckPermission("multiAgent:feedback:edit")
    @Log(title = "处理AI回答反馈", businessType = BusinessType.UPDATE)
    @PutMapping("/{id}/handle")
    public R<MaFeedbackVo> handle(@NotNull @PathVariable Long id,
                                  @Valid @RequestBody MaFeedbackHandleBo bo) {
        return R.ok(feedbackService.handle(id, bo));
    }
}
