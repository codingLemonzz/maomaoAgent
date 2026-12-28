package org.dromara.system.controller.system;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.system.domain.SysOssExt;
import org.dromara.system.domain.bo.SysUserBo;
import org.dromara.system.domain.vo.SysOssVo;
import org.dromara.system.service.ISysOssService;
import org.dromara.system.service.ISysUserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 验证个人头像上传契约、格式限制及当前用户写入边界。 */
class SysProfileControllerTest {
    private ISysUserService users;
    private ISysOssService ossService;
    private SysProfileController controller;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        users = mock(ISysUserService.class);
        ossService = mock(ISysOssService.class);
        controller = new SysProfileController(users, ossService);
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @ParameterizedTest
    @CsvSource({"avatar.txt,text/plain", "avatar.svg,image/svg+xml", "avatar.png,image/png", "avatar.webp,image/webp"})
    void rejectsNonImagesIncludingSpoofedImageExtensions(String name, String mime) throws Exception {
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(42L);
            var file = new MockMultipartFile("file", name, mime, "not an image".getBytes(StandardCharsets.UTF_8));
            String body = mvc.perform(multipart("/system/user/profile/avatar").file(file))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            var result = JsonMapper.builder().build().readTree(body);
            assertEquals(500, result.path("code").asInt());
            assertEquals("仅支持上传 JPG、PNG、WEBP 或 GIF 格式的图片，且不超过 5MB", result.path("msg").asString());
            verifyNoInteractions(users, ossService);
        }
    }

    @Test
    void rejectsEmptyOversizedAndMismatchedImages() throws Exception {
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(42L);
            assertEquals(500, controller.avatar(new MockMultipartFile("file", "a.png", "image/png", new byte[0])).getCode());
            MultipartFile oversized = mock(MultipartFile.class);
            when(oversized.getOriginalFilename()).thenReturn("a.png");
            when(oversized.getSize()).thenReturn(5L * 1024 * 1024 + 1);
            assertEquals(500, controller.avatar(oversized).getCode());
            assertEquals(500, controller.avatar(new MockMultipartFile("file", "a.png", "image/png",
                "GIF89a123456".getBytes(StandardCharsets.US_ASCII))).getCode());
            verifyNoInteractions(users, ossService);
        }
    }

    @Test
    void uploadPersistsOnlyCurrentUserAvatarWithoutOssUploadPermission() throws Exception {
        var method = SysProfileController.class.getMethod("avatar", MultipartFile.class);
        assertNotNull(method.getAnnotation(SaCheckLogin.class));
        assertNull(method.getAnnotation(SaCheckPermission.class));
        assertNull(SysProfileController.class.getAnnotation(SaCheckPermission.class));
        var file = new MockMultipartFile("file", "avatar.PNG", "image/png",
            new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 0});
        SysOssVo oss = new SysOssVo();
        oss.setOssId(1769000000000000456L);
        oss.setUrl("https://files.example/avatar.png");
        when(ossService.upload(any(MultipartFile.class), any(SysOssExt.class))).thenReturn(oss);
        when(users.updateUserProfile(any(SysUserBo.class))).thenReturn(1);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(42L);
            String body = mvc.perform(multipart("/system/user/profile/avatar").file(file).param("userId", "999"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            var result = JsonMapper.builder().build().readTree(body);
            assertEquals(200, result.path("code").asInt());
            assertEquals(oss.getUrl(), result.path("data").path("imgUrl").asString());
            assertEquals("1769000000000000456", result.path("data").path("ossId").asString());
            var user = ArgumentCaptor.forClass(SysUserBo.class);
            verify(users).updateUserProfile(user.capture());
            assertEquals(42L, user.getValue().getUserId());
            assertEquals(oss.getOssId(), user.getValue().getAvatar());
            assertNull(user.getValue().getNickName());
            var ext = ArgumentCaptor.forClass(SysOssExt.class);
            verify(ossService).upload(any(MultipartFile.class), ext.capture());
            assertEquals("avatar", ext.getValue().getBizType());
            verifyNoMoreInteractions(users, ossService);
        }
    }

    @ParameterizedTest
    @CsvSource({"a.jpg,FFD8FF000000000000000000", "a.jpeg,FFD8FF000000000000000000", "a.gif,474946383961000000000000", "a.webp,524946460000000057454250"})
    void acceptsSupportedImageSignatures(String name, String hex) throws Exception {
        SysOssVo oss = new SysOssVo();
        oss.setOssId(1L);
        oss.setUrl("https://files.example/" + name);
        when(ossService.upload(any(MultipartFile.class), any(SysOssExt.class))).thenReturn(oss);
        when(users.updateUserProfile(any(SysUserBo.class))).thenReturn(1);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(42L);
            assertEquals(200, controller.avatar(new MockMultipartFile("file", name, "image/*",
                java.util.HexFormat.of().parseHex(hex))).getCode());
        }
    }

    @Test
    void failedProfileWriteDeletesNewUploadAndReturnsFailure() throws Exception {
        SysOssVo oss = new SysOssVo();
        oss.setOssId(123L);
        when(ossService.upload(any(MultipartFile.class), any(SysOssExt.class))).thenReturn(oss);
        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(42L);
            var result = controller.avatar(new MockMultipartFile("file", "a.gif", "image/gif",
                "GIF89a123456".getBytes(StandardCharsets.US_ASCII)));
            assertEquals(500, result.getCode());
            verify(ossService).deleteWithValidByIds(List.of(123L), false);
        }
    }
}
