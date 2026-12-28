package org.dromara.multiagent.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import jakarta.servlet.http.HttpServletResponse;
import org.dromara.common.core.utils.file.FileUtils;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.multiagent.domain.MaSkill;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.web.core.BaseController;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.multiagent.domain.bo.*;
import org.dromara.multiagent.domain.vo.*;
import org.dromara.multiagent.service.*;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.util.List;

/** Skill 管理接口。 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/multiAgent/skill")
public class MaSkillController extends BaseController {
    private final IMaSkillService skillService;
    private final IMaResourceAuthService authService;
    private final SkillPackageService packageService;

    /** 分页查询注册。 */
    @SaCheckPermission("multiAgent:skill:list")
    @GetMapping("/list")
    public R<PageResult<MaSkillVo>> list(MaSkillBo bo, PageQuery pageQuery) {
        return R.ok(skillService.queryPageList(bo, pageQuery));
    }

    /** 查询注册详情。 */
    @SaCheckPermission("multiAgent:skill:query")
    @GetMapping("/{id}")
    public R<MaSkillVo> getInfo(@NotNull @PathVariable Long id) {
        return R.ok(skillService.queryById(id));
    }

    /** 新增注册。 */
    @SaCheckPermission("multiAgent:skill:add")
    @Log(title = "Skill", businessType = BusinessType.INSERT)
    @RepeatSubmit
    @PostMapping
    public R<Void> add(@Validated(AddGroup.class) @RequestBody MaSkillBo bo) {
        return toAjax(skillService.insertByBo(bo));
    }

    /** 更新注册。 */
    @SaCheckPermission("multiAgent:skill:edit")
    @Log(title = "Skill", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PutMapping
    public R<Void> edit(@Validated(EditGroup.class) @RequestBody MaSkillBo bo) {
        return toAjax(skillService.updateByBo(bo));
    }

    /** 删除注册。 */
    @SaCheckPermission("multiAgent:skill:remove")
    @Log(title = "Skill", businessType = BusinessType.DELETE)
    @DeleteMapping("/{ids}")
    public R<Void> remove(@NotEmpty @PathVariable Long[] ids) {
        return toAjax(skillService.deleteWithValidByIds(List.of(ids), true));
    }

    /** 替换部门、角色及用户授权。 */
    @SaCheckPermission("multiAgent:skill:edit")
    @Log(title = "Skill授权", businessType = BusinessType.UPDATE)
    @PutMapping("/{id}/auth")
    public R<Void> auth(@PathVariable Long id,
                        @RequestParam(required = false) String scopeType,
                        @Valid @RequestBody List<@Valid MaResourceAuthBo> grants) {
        authService.replaceAuth("SKILL", id, scopeType, grants);
        return R.ok();
    }

    /** 读取授权供管理表单回显。 */
    @SaCheckPermission("multiAgent:skill:query")
    @GetMapping("/{id}/auth")
    public R<List<MaResourceAuthVo>> auth(@PathVariable Long id) {
        return R.ok(authService.queryByResource("SKILL", id));
    }

    /** 预检单个技能 ZIP，不写入存储。 */
    @SaCheckPermission(value = {"multiAgent:skill:add", "multiAgent:skill:edit"}, mode = SaMode.OR)
    @PostMapping("/package/inspect")
    public R<SkillPackageInspectVo> inspect(@RequestParam MultipartFile file) {
        return R.ok(packageService.inspect(file));
    }

    /** 导入或覆盖升级技能包。 */
    @SaCheckPermission(value = {"multiAgent:skill:add", "multiAgent:skill:edit"}, mode = SaMode.OR)
    @Log(title = "Skill包导入", businessType = BusinessType.IMPORT)
    @RepeatSubmit
    @PostMapping("/package/import")
    public R<MaSkillVo> importPackage(@RequestParam MultipartFile file, @Valid @ModelAttribute SkillPackageImportBo bo) {
        return R.ok(packageService.importPackage(file, bo));
    }

    /** 完整替换包内文件，保留技能身份和授权。 */
    @SaCheckPermission("multiAgent:skill:edit")
    @Log(title = "Skill包替换", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PostMapping("/{id}/package/replace")
    public R<MaSkillVo> replace(@PathVariable Long id, @RequestParam MultipartFile file) {
        return R.ok(packageService.replacePackage(id, file));
    }

    /** 下载技能包，旧版技能生成 SKILL.md ZIP。 */
    @SaCheckPermission("multiAgent:skill:query")
    @Log(title = "Skill包导出", businessType = BusinessType.EXPORT)
    @GetMapping("/{id}/export")
    public void export(@PathVariable Long id, HttpServletResponse response) throws IOException {
        MaSkill skill = packageService.requireSkill(id, false);
        byte[] bytes = packageService.exportPackage(skill);
        response.setContentType("application/zip");
        response.setHeader("Cache-Control", "no-store");
        response.setContentLengthLong(bytes.length);
        FileUtils.setAttachmentResponseHeader(response, skill.getSkillKey() + "-" + skill.getVersion() + ".zip");
        response.getOutputStream().write(bytes);
    }

    /** 列出规范化的包文件。 */
    @SaCheckPermission("multiAgent:skill:query")
    @GetMapping("/{id}/files")
    public R<SkillFileTreeVo> files(@PathVariable Long id) { return R.ok(packageService.files(id)); }

    /** 读取文本或图片预览。 */
    @SaCheckPermission("multiAgent:skill:query")
    @GetMapping("/{id}/file")
    public R<SkillFileContentVo> file(@PathVariable Long id, @RequestParam String path) {
        return R.ok(packageService.readFile(id, path));
    }

    /** 保存或创建文本文件。 */
    @SaCheckPermission("multiAgent:skill:edit")
    @Log(title = "Skill文件保存", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PutMapping("/{id}/file")
    public R<SkillFileTreeVo> writeFile(@PathVariable Long id, @Valid @RequestBody SkillFileEditBo bo) {
        return R.ok(packageService.editFiles(id, bo, "write", null));
    }

    /** 创建空目录。 */
    @SaCheckPermission("multiAgent:skill:edit")
    @Log(title = "Skill目录创建", businessType = BusinessType.INSERT)
    @RepeatSubmit
    @PostMapping("/{id}/mkdir")
    public R<SkillFileTreeVo> mkdir(@PathVariable Long id, @Valid @RequestBody SkillFileEditBo bo) {
        return R.ok(packageService.editFiles(id, bo, "mkdir", null));
    }

    /** 移动或重命名文件和目录。 */
    @SaCheckPermission("multiAgent:skill:edit")
    @Log(title = "Skill文件重命名", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PostMapping("/{id}/file/rename")
    public R<SkillFileTreeVo> rename(@PathVariable Long id, @Valid @RequestBody SkillFileEditBo bo) {
        return R.ok(packageService.editFiles(id, bo, "rename", null));
    }

    /** 删除文件或目录前缀。 */
    @SaCheckPermission("multiAgent:skill:edit")
    @Log(title = "Skill文件删除", businessType = BusinessType.DELETE)
    @DeleteMapping("/{id}/file")
    public R<SkillFileTreeVo> deleteFile(@PathVariable Long id, @RequestParam String path,
        @RequestParam(required = false) String expectedSha256) {
        SkillFileEditBo bo = new SkillFileEditBo();
        bo.setPath(path); bo.setExpectedSha256(expectedSha256);
        return R.ok(packageService.editFiles(id, bo, "delete", null));
    }

    /** 上传文本或安全资源文件。 */
    @SaCheckPermission("multiAgent:skill:edit")
    @Log(title = "Skill文件上传", businessType = BusinessType.INSERT)
    @RepeatSubmit
    @PostMapping("/{id}/file/upload")
    public R<SkillFileTreeVo> upload(@PathVariable Long id, @RequestParam MultipartFile file,
        @RequestParam(required = false) String dirPath, @RequestParam(required = false) String expectedSha256) {
        String name = file.getOriginalFilename();
        if (name == null || name.isBlank() || name.contains("/") || name.contains("\\")) {
            throw new ServiceException("上传文件名非法");
        }
        SkillFileEditBo bo = new SkillFileEditBo();
        bo.setPath(dirPath == null || dirPath.isBlank() ? name : dirPath.replaceFirst("/$", "") + "/" + name);
        bo.setExpectedSha256(expectedSha256);
        return R.ok(packageService.editFiles(id, bo, "upload", file));
    }

}
