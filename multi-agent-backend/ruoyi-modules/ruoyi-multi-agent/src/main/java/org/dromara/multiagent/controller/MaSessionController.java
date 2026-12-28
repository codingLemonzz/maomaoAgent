package org.dromara.multiagent.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.*;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.web.core.BaseController;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.multiagent.domain.bo.MaSessionBo;
import org.dromara.multiagent.domain.bo.MaSessionForkBo;
import org.dromara.multiagent.domain.bo.MaSessionTruncateBo;
import jakarta.validation.Valid;
import java.util.Map;
import org.dromara.multiagent.domain.vo.*;
import org.dromara.multiagent.service.*;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import java.util.List;

/** 员工本人会话、消息、轨迹及文件记录接口。 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/multiAgent/session")
@SaCheckPermission("multiAgent:session:use")
public class MaSessionController extends BaseController {
    private final IMaSessionService sessionService;
    private final IMaMessageService messageService;
    private final IMaExecutionTraceService traceService;
    private final IMaSessionFileService fileService;
    private final ResourceAuthFilterService authFilterService;

    /** 员工工作台的技能 / 子 Agent 自动补全清单。 */
    @GetMapping("/capabilities")
    public R<MaSessionCapabilitiesVo> capabilities() {
        return R.ok(authFilterService.capabilities());
    }

    /** 分页列出本人的会话。 */
    @GetMapping("/list")
    public R<PageResult<MaSessionVo>> list(MaSessionBo bo, PageQuery pageQuery) {
        return R.ok(sessionService.queryPageList(bo, pageQuery));
    }

    /** 查看本人会话。 */
    @GetMapping("/{id}")
    public R<MaSessionVo> getInfo(@NotNull @PathVariable Long id) {
        return R.ok(sessionService.queryById(id));
    }

    /** 新建会话并返回主键及网关标识。 */
    @RepeatSubmit
    @PostMapping
    public R<MaSessionVo> add(@Validated(AddGroup.class) @RequestBody MaSessionBo bo) {
        return R.ok(sessionService.insertByBo(bo));
    }

    /** 修改本人会话标题、分组或置顶状态。 */
    @PutMapping
    public R<Void> edit(@Validated(EditGroup.class) @RequestBody MaSessionBo bo) {
        return toAjax(sessionService.updateByBo(bo));
    }

    /** 删除本人会话及关联记录。 */
    @Log(title = "个人 Agent 会话", businessType = BusinessType.DELETE)
    @DeleteMapping("/{id}")
    public R<Void> remove(@NotNull @PathVariable Long id) {
        return toAjax(sessionService.deleteById(id));
    }

    /** 查询本人会话消息。 */
    @GetMapping("/{id}/messages")
    public R<List<MaMessageVo>> messages(@PathVariable Long id) {
        return R.ok(messageService.queryBySession(id));
    }

    /** 查询本人会话执行轨迹。 */
    @GetMapping("/{id}/traces")
    public R<List<MaExecutionTraceVo>> traces(@PathVariable Long id) {
        return R.ok(traceService.queryBySession(id));
    }

    /** 列出本人会话文件（不暴露宿主机路径或永久地址）。 */
    @GetMapping("/{id}/files")
    public R<List<MaSessionFileVo>> files(@PathVariable Long id) {
        return R.ok(fileService.queryBySession(id));
    }

    /** 从指定消息位置分支出新会话。 */
    @PostMapping("/{id}/fork")
    public R<MaSessionVo> fork(@NotNull @PathVariable Long id,
                               @Valid @RequestBody(required = false) MaSessionForkBo bo) {
        return R.ok(sessionService.fork(id, bo));
    }

    /** 从指定消息起截断后续轮次（用于重新生成或编辑重发）。 */
    @PostMapping("/{id}/truncate")
    public R<Map<String, Object>> truncate(@NotNull @PathVariable Long id,
                                           @Valid @RequestBody MaSessionTruncateBo bo) {
        int deleted = sessionService.truncateFrom(id, bo.getFromMessageId());
        return R.ok(Map.of("deletedMessages", deleted));
    }
}
