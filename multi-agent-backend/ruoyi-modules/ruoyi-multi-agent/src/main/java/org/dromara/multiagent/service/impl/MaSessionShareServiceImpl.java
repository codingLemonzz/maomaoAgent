package org.dromara.multiagent.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.multiagent.domain.MaAgent;
import org.dromara.multiagent.domain.MaMessage;
import org.dromara.multiagent.domain.MaSession;
import org.dromara.multiagent.domain.MaSessionFile;
import org.dromara.multiagent.domain.MaSessionShare;
import org.dromara.multiagent.domain.bo.MaSessionShareCreateBo;
import org.dromara.multiagent.domain.vo.MaMessageVo;
import org.dromara.multiagent.domain.vo.MaSessionFileVo;
import org.dromara.multiagent.domain.vo.MaSessionShareDetailVo;
import org.dromara.multiagent.domain.vo.MaSessionShareVo;
import org.dromara.multiagent.mapper.MaAgentMapper;
import org.dromara.multiagent.mapper.MaMessageMapper;
import org.dromara.multiagent.mapper.MaSessionFileMapper;
import org.dromara.multiagent.mapper.MaSessionMapper;
import org.dromara.multiagent.mapper.MaSessionShareMapper;
import org.dromara.multiagent.service.IMaSessionFileService;
import org.dromara.multiagent.service.IMaSessionService;
import org.dromara.multiagent.service.IMaSessionShareService;
import org.dromara.system.api.UserService;
import org.dromara.system.api.domain.UserDTO;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/** 企业内会话只读分享实现。 */
@Slf4j
@RequiredArgsConstructor
@Service
public class MaSessionShareServiceImpl implements IMaSessionShareService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter DATE_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final MaSessionShareMapper shareMapper;
    private final IMaSessionService sessionService;
    private final MaSessionMapper sessionMapper;
    private final MaMessageMapper messageMapper;
    private final MaSessionFileMapper fileMapper;
    private final MaAgentMapper agentMapper;
    private final IMaSessionFileService fileService;
    private final ObjectProvider<UserService> userServiceProvider;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MaSessionShareVo createShare(Long sessionId, MaSessionShareCreateBo bo) {
        MaSession session = sessionService.requireOwned(sessionId);
        MaSessionShare share = new MaSessionShare();
        share.setShareToken(generateToken());
        share.setSessionId(session.getId());
        share.setOwnerUserId(session.getUserId());
        String customTitle = bo == null ? null : bo.getTitle();
        share.setTitle(StringUtils.isNotBlank(customTitle)
            ? customTitle.strip()
            : StringUtils.blankToDefault(session.getTitle(), "AI 工作台对话分享"));
        Integer expireDays = bo == null ? null : bo.getExpireDays();
        LocalDateTime now = LocalDateTime.now();
        share.setExpireTime(expireDays != null && expireDays > 0 ? now.plusDays(Math.min(expireDays, 365)) : null);
        share.setRevoked("0");
        share.setViewCount(0);
        share.setCreateTime(now);
        if (shareMapper.insert(share) != 1) {
            throw new ServiceException("创建分享链接失败");
        }
        return toVo(share);
    }

    @Override
    public List<MaSessionShareVo> listBySession(Long sessionId) {
        MaSession session = sessionService.requireOwned(sessionId);
        return shareMapper.selectList(QueryBuilder.lambda(MaSessionShare.class)
            .eq(MaSessionShare::getSessionId, session.getId())
            .eq(MaSessionShare::getOwnerUserId, session.getUserId())
            .orderByDesc(MaSessionShare::getCreateTime)
            .orderByDesc(MaSessionShare::getId).build())
            .stream().map(this::toVo).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean revokeShare(Long shareId) {
        Long userId = LoginHelper.getUserId();
        if (shareId == null || userId == null) {
            throw new ServiceException("分享记录不存在或无权操作");
        }
        MaSessionShare share = shareMapper.selectById(shareId);
        if (share == null || !userId.equals(share.getOwnerUserId())) {
            throw new ServiceException("分享记录不存在或无权操作");
        }
        return shareMapper.update(null, new LambdaUpdateWrapper<MaSessionShare>()
            .eq(MaSessionShare::getId, shareId)
            .eq(MaSessionShare::getOwnerUserId, userId)
            .set(MaSessionShare::getRevoked, "1")) == 1;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MaSessionShareDetailVo viewShare(String token) {
        MaSessionShare share = requireActiveShare(token);
        MaSession session = sessionMapper.selectById(share.getSessionId());
        if (session == null) {
            throw new ServiceException("原会话已删除，无法查看分享内容", 404);
        }
        shareMapper.update(null, new LambdaUpdateWrapper<MaSessionShare>()
            .eq(MaSessionShare::getId, share.getId())
            .setSql("view_count = COALESCE(view_count, 0) + 1"));
        share.setViewCount((share.getViewCount() == null ? 0 : share.getViewCount()) + 1);

        List<MaMessageVo> messages = messageMapper.selectVoList(QueryBuilder.lambda(MaMessage.class)
            .eq(MaMessage::getSessionId, session.getId())
            .orderByAsc(MaMessage::getCreateTime)
            .orderByAsc(MaMessage::getId).build());
        List<MaSessionFileVo> files = fileMapper.selectVoList(QueryBuilder.lambda(MaSessionFile.class)
            .eq(MaSessionFile::getSessionId, session.getId())
            .orderByAsc(MaSessionFile::getCreateTime)
            .orderByAsc(MaSessionFile::getId).build());

        MaSessionShareDetailVo detail = new MaSessionShareDetailVo();
        detail.setShare(toVo(share));
        detail.setOwnerNickName(resolveUserNickName(share.getOwnerUserId()));
        MaAgent agent = session.getMainAgentId() == null ? null : agentMapper.selectById(session.getMainAgentId());
        detail.setAgentName(agent != null && StringUtils.isNotBlank(agent.getAgentName()) ? agent.getAgentName() : "企业智能主脑");
        detail.setMessages(messages);
        detail.setFiles(files);
        return detail;
    }

    @Override
    public void downloadSharedFile(String token, Long fileId, HttpServletResponse response) {
        MaSessionShare share = requireActiveShare(token);
        fileService.downloadForShare(fileId, share.getSessionId(), response);
    }

    @Override
    public void previewSharedFilePdf(String token, Long fileId, HttpServletResponse response) {
        MaSessionShare share = requireActiveShare(token);
        fileService.previewPdfForShare(fileId, share.getSessionId(), response);
    }

    private MaSessionShare requireActiveShare(String token) {
        if (StringUtils.isBlank(token) || token.length() > 64) {
            throw new ServiceException("分享链接无效", 404);
        }
        MaSessionShare share = shareMapper.selectOne(QueryBuilder.lambda(MaSessionShare.class)
            .eq(MaSessionShare::getShareToken, token.strip()).build());
        if (share == null) {
            throw new ServiceException("分享链接不存在", 404);
        }
        if ("1".equals(share.getRevoked())) {
            throw new ServiceException("该分享链接已被创建人撤销", 410);
        }
        if (share.getExpireTime() != null && share.getExpireTime().isBefore(LocalDateTime.now())) {
            throw new ServiceException("该分享链接已过期", 410);
        }
        return share;
    }

    private String resolveUserNickName(Long userId) {
        if (userId == null) { return "企业同事"; }
        UserService userService = userServiceProvider.getIfAvailable();
        if (userService == null) { return "用户 #" + userId; }
        try {
            List<UserDTO> users = userService.selectListByIds(Set.of(userId));
            if (users != null && !users.isEmpty()) {
                UserDTO user = users.getFirst();
                return StringUtils.blankToDefault(user.getNickName(), StringUtils.blankToDefault(user.getUserName(), "用户 #" + userId));
            }
        } catch (Exception e) {
            log.debug("查询分享人昵称失败: {}", e.getClass().getSimpleName());
        }
        return "用户 #" + userId;
    }

    private String generateToken() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private MaSessionShareVo toVo(MaSessionShare entity) {
        MaSessionShareVo vo = new MaSessionShareVo();
        vo.setId(entity.getId() == null ? "" : String.valueOf(entity.getId()));
        vo.setShareToken(entity.getShareToken());
        vo.setSessionId(entity.getSessionId() == null ? "" : String.valueOf(entity.getSessionId()));
        vo.setTitle(entity.getTitle());
        vo.setExpireTime(entity.getExpireTime() == null ? "" : entity.getExpireTime().format(DATE_TIME_FMT));
        vo.setRevoked("1".equals(entity.getRevoked()));
        vo.setExpired(entity.getExpireTime() != null && entity.getExpireTime().isBefore(LocalDateTime.now()));
        vo.setViewCount(entity.getViewCount() == null ? 0 : entity.getViewCount());
        vo.setCreateTime(entity.getCreateTime() == null ? "" : entity.getCreateTime().format(DATE_TIME_FMT));
        return vo;
    }
}
