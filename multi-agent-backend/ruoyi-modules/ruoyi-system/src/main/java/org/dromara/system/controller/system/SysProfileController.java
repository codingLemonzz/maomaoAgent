package org.dromara.system.controller.system;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.io.FileUtil;
import cn.hutool.crypto.digest.BCrypt;
import cn.dev33.satoken.annotation.SaCheckLogin;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.encrypt.annotation.ApiEncrypt;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.helper.DataPermissionHelper;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.web.core.BaseController;
import org.dromara.system.domain.SysOssExt;
import org.dromara.system.domain.bo.SysUserBo;
import org.dromara.system.domain.bo.SysUserProfileBo;
import org.dromara.system.domain.vo.ProfileUserVo;
import org.dromara.system.domain.vo.AvatarVo;
import org.dromara.system.domain.vo.SysOssVo;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.service.ISysUserService;
import org.dromara.system.service.ISysOssService;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 个人信息 业务处理
 *
 * @author Lion Li
 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/system/user/profile")
public class SysProfileController extends BaseController {

    private final ISysUserService userService;
    private final ISysOssService ossService;

    /**
     * 获取当前登录用户的个人中心信息。
     *
     * @return 用户信息、角色组和岗位组
     */
    @GetMapping
    public R<ProfileVo> profile() {
        SysUserVo user = userService.selectUserById(LoginHelper.getUserId());
        String roleGroup = userService.selectUserRoleGroup(user.getUserId());
        String postGroup = userService.selectUserPostGroup(user.getUserId());
        // 单独做一个vo专门给个人中心用 避免数据被脱敏
        ProfileUserVo profileUser = BeanUtil.toBean(user, ProfileUserVo.class);
        ProfileVo profileVo = new ProfileVo(profileUser, roleGroup, postGroup);
        return R.ok(profileVo);
    }

    /**
     * 修改当前登录用户的个人资料。
     *
     * @param profile 个人资料参数
     * @return 操作结果
     */
    @RepeatSubmit
    @Log(title = "个人信息", businessType = BusinessType.UPDATE)
    @PutMapping
    public R<Void> updateProfile(@Validated @RequestBody SysUserProfileBo profile) {
        SysUserBo user = BeanUtil.toBean(profile, SysUserBo.class);
        user.setUserId(LoginHelper.getUserId());
        String username = LoginHelper.getUsername();
        if (StringUtils.isNotEmpty(user.getPhoneNumber()) && !userService.checkPhoneUnique(user)) {
            return R.fail("修改用户'" + username + "'失败，手机号码已存在");
        }
        if (StringUtils.isNotEmpty(user.getEmail()) && !userService.checkEmailUnique(user)) {
            return R.fail("修改用户'" + username + "'失败，邮箱账号已存在");
        }
        int rows = DataPermissionHelper.ignore(() -> userService.updateUserProfile(user));
        if (rows > 0) {
            return R.ok();
        }
        return R.fail("修改个人信息异常，请联系管理员");
    }

    /**
     * 上传并保存当前登录用户的头像，无需后台 OSS 管理权限。
     *
     * @param file 不超过 5MB 的图片
     * @return 头像访问地址及 OSS ID
     * @throws IOException 读取图片失败
     */
    @SaCheckLogin
    @Log(title = "个人头像", businessType = BusinessType.UPDATE)
    @PostMapping(value = "/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<AvatarVo> avatar(@RequestPart("file") MultipartFile file) throws IOException {
        Long userId = LoginHelper.getUserId();
        String invalidMessage = "仅支持上传 JPG、PNG、WEBP 或 GIF 格式的图片，且不超过 5MB";
        String extension = StringUtils.defaultString(FileUtil.extName(file.getOriginalFilename())).toLowerCase(Locale.ROOT);
        if (file.isEmpty() || file.getSize() > 5L * 1024 * 1024
            || !List.of("jpg", "jpeg", "png", "webp", "gif").contains(extension)) {
            return R.fail(invalidMessage);
        }
        byte[] header;
        try (var stream = file.getInputStream()) {
            header = stream.readNBytes(12);
        }
        String signature = new String(header, StandardCharsets.ISO_8859_1);
        boolean validImage = switch (extension) {
            case "png" -> header.length >= 8 && Arrays.equals(Arrays.copyOf(header, 8),
                new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10});
            case "jpg", "jpeg" -> header.length >= 3 && header[0] == (byte) 0xff
                && header[1] == (byte) 0xd8 && header[2] == (byte) 0xff;
            case "gif" -> signature.startsWith("GIF87a") || signature.startsWith("GIF89a");
            case "webp" -> header.length >= 12 && signature.startsWith("RIFF") && signature.substring(8, 12).equals("WEBP");
            default -> false;
        };
        if (!validImage) {
            return R.fail(invalidMessage);
        }
        SysOssExt ext = new SysOssExt();
        ext.setBizType("avatar");
        SysOssVo oss = ossService.upload(file, ext);
        SysUserBo user = new SysUserBo();
        user.setUserId(userId);
        user.setAvatar(oss.getOssId());
        int rows = DataPermissionHelper.ignore(() -> userService.updateUserProfile(user));
        if (rows <= 0) {
            ossService.deleteWithValidByIds(List.of(oss.getOssId()), false);
            return R.fail("修改头像失败，请重试");
        }
        return R.ok(new AvatarVo(oss.getUrl(), oss.getOssId().toString()));
    }

    /**
     * 重置密码
     *
     * @param bo 新旧密码
     * @return 操作结果
     */
    @RepeatSubmit
    @ApiEncrypt
    @Log(title = "个人信息", businessType = BusinessType.UPDATE)
    @PutMapping("/updatePwd")
    public R<Void> updatePwd(@Validated @RequestBody SysUserPasswordBo bo) {
        SysUserVo user = userService.selectUserById(LoginHelper.getUserId());
        String password = user.getPassword();
        if (!BCrypt.checkpw(bo.oldPassword(), password)) {
            return R.fail("修改密码失败，旧密码错误");
        }
        if (BCrypt.checkpw(bo.newPassword(), password)) {
            return R.fail("新密码不能与旧密码相同");
        }
        int rows = DataPermissionHelper.ignore(() -> userService.resetUserPwd(user.getUserId(), BCrypt.hashpw(bo.newPassword())));
        if (rows > 0) {
            return R.ok();
        }
        return R.fail("修改密码异常，请联系管理员");
    }

    /**
     * 用户个人信息
     *
     * @param user      用户信息
     * @param roleGroup 用户所属角色组
     * @param postGroup 用户所属岗位组
     */
    public record ProfileVo(ProfileUserVo user, String roleGroup, String postGroup) {
    }

    /**
     * 用户密码修改
     *
     * @param oldPassword 旧密码
     * @param newPassword 新密码
     */
    public record SysUserPasswordBo(
        @NotBlank(message = "旧密码不能为空") String oldPassword,
        @NotBlank(message = "新密码不能为空") String newPassword) {
    }

}
