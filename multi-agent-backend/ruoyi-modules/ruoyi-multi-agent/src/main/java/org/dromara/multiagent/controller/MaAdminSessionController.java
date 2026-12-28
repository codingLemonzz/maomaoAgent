package org.dromara.multiagent.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.web.core.BaseController;
import org.dromara.multiagent.domain.bo.MaAdminSessionQueryBo;
import org.dromara.multiagent.domain.vo.MaAdminSessionDetailVo;
import org.dromara.multiagent.domain.vo.MaAdminSessionUserGroupVo;
import org.dromara.multiagent.domain.vo.MaAdminSessionVo;
import org.dromara.multiagent.service.IMaAdminSessionService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 管理员全员历史会话管理与检索接口，普通用户无权访问。 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/multiAgent/admin/session")
public class MaAdminSessionController extends BaseController {

    private final IMaAdminSessionService adminSessionService;

    /** 分页检索所有用户的历史会话（支持标题、消息内容、精确用户ID、用户关键词、状态、无痕与时间范围）。 */
    @SaCheckPermission("multiAgent:session:list")
    @GetMapping("/list")
    public R<PageResult<MaAdminSessionVo>> list(@Valid MaAdminSessionQueryBo bo, PageQuery pageQuery) {
        return R.ok(adminSessionService.queryPageList(bo, pageQuery));
    }

    /** 分页返回按用户分组的会话摘要（懒加载第一级，避免全量加载所有会话）。 */
    @SaCheckPermission("multiAgent:session:list")
    @GetMapping("/users")
    public R<PageResult<MaAdminSessionUserGroupVo>> users(
        @RequestParam(required = false) @Size(max = 200) String keyword,
        PageQuery pageQuery
    ) {
        return R.ok(adminSessionService.queryUserGroups(keyword, pageQuery));
    }

    /** 只读查看指定会话的完整对话、执行轨迹与文件元数据。 */
    @SaCheckPermission("multiAgent:session:query")
    @GetMapping("/{id}/detail")
    public R<MaAdminSessionDetailVo> detail(@NotNull @PathVariable Long id) {
        return R.ok(adminSessionService.queryDetail(id));
    }

    /** 管理员只读预览/下载任意用户的会话文件或产物。 */
    @SaCheckPermission("multiAgent:session:query")
    @GetMapping("/file/{fileId}/download")
    public void downloadFile(@NotNull @PathVariable Long fileId, HttpServletResponse response) {
        adminSessionService.downloadFile(fileId, response);
    }

    /** 管理员只读高保真 PDF 预览任意用户的 Office 会话文件或产物。 */
    @SaCheckPermission("multiAgent:session:query")
    @GetMapping("/file/{fileId}/preview-pdf")
    public void previewPdfFile(@NotNull @PathVariable Long fileId, HttpServletResponse response) {
        adminSessionService.previewPdfFile(fileId, response);
    }

    /** 管理员删除历史会话。 */
    @SaCheckPermission("multiAgent:session:remove")
    @Log(title = "历史会话管理", businessType = BusinessType.DELETE)
    @DeleteMapping("/{ids}")
    public R<Void> remove(@NotEmpty @PathVariable List<Long> ids) {
        return toAjax(adminSessionService.deleteByIds(ids));
    }
}
