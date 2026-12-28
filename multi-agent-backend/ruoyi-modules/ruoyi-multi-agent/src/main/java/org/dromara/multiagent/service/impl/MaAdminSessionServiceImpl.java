package org.dromara.multiagent.service.impl;

import cn.hutool.core.convert.Convert;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.bo.MaAdminSessionQueryBo;
import org.dromara.multiagent.domain.vo.*;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.IMaAdminSessionService;
import org.dromara.multiagent.service.IMaSessionFileService;
import org.dromara.system.api.UserService;
import org.dromara.system.api.domain.UserDTO;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 管理员历史会话查询、全文搜索、只读详情与清理实现。 */
@Slf4j
@RequiredArgsConstructor
@Service
public class MaAdminSessionServiceImpl implements IMaAdminSessionService {

    private static final DateTimeFormatter DATE_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final MaSessionMapper sessionMapper;
    private final MaMessageMapper messageMapper;
    private final MaExecutionTraceMapper traceMapper;
    private final MaSessionFileMapper fileMapper;
    private final MaAgentMapper agentMapper;
    private final ObjectProvider<UserService> userServiceProvider;
    private final ObjectProvider<IMaSessionFileService> fileServiceProvider;

    @Override
    public PageResult<MaAdminSessionVo> queryPageList(MaAdminSessionQueryBo bo, PageQuery pageQuery) {
        MaAdminSessionQueryBo query = bo == null ? new MaAdminSessionQueryBo() : bo;
        LambdaQueryWrapper<MaSession> lqw = new LambdaQueryWrapper<>();

        if (query.getUserId() != null) {
            lqw.eq(MaSession::getUserId, query.getUserId());
        }

        if (StringUtils.isNotBlank(query.getUserKeyword())) {
            String uk = query.getUserKeyword().strip();
            Set<Long> matchedUserIds = findUserIdsByKeyword(uk);
            if (matchedUserIds.isEmpty()) {
                return PageResult.build(List.of(), 0L);
            }
            lqw.in(MaSession::getUserId, matchedUserIds);
        }

        if (StringUtils.isNotBlank(query.getKeyword())) {
            String kw = query.getKeyword().strip();
            List<Long> msgSessionIds = sessionMapper.selectSessionIdsByMessageKeyword(kw);
            lqw.and(w -> {
                w.like(MaSession::getTitle, kw).or().like(MaSession::getSessionKey, kw);
                if (msgSessionIds != null && !msgSessionIds.isEmpty()) {
                    w.or().in(MaSession::getId, msgSessionIds);
                }
            });
        }

        if (query.getMainAgentId() != null) {
            lqw.eq(MaSession::getMainAgentId, query.getMainAgentId());
        }
        if (StringUtils.isNotBlank(query.getSandboxStatus())) {
            lqw.eq(MaSession::getSandboxStatus, query.getSandboxStatus().strip());
        }
        if (StringUtils.isNotBlank(query.getIncognito())) {
            lqw.eq(MaSession::getIncognito, query.getIncognito().strip());
        }
        LocalDateTime begin = parseTime(query.getBeginTime(), false);
        LocalDateTime end = parseTime(query.getEndTime(), true);
        if (begin != null) {
            lqw.ge(MaSession::getLastActiveTime, begin);
        }
        if (end != null) {
            lqw.le(MaSession::getLastActiveTime, end);
        }
        lqw.orderByDesc(MaSession::getLastActiveTime).orderByDesc(MaSession::getId);

        Page<MaSession> page = sessionMapper.selectPage(pageQuery.build(), lqw);
        if (page.getRecords().isEmpty()) {
            return PageResult.build(List.of(), page.getTotal());
        }
        List<MaAdminSessionVo> vos = enrichSessions(page.getRecords());
        return PageResult.build(vos, page.getTotal());
    }

    @Override
    public PageResult<MaAdminSessionUserGroupVo> queryUserGroups(String keyword, PageQuery pageQuery) {
        String kw = StringUtils.isBlank(keyword) ? null : keyword.strip();
        Set<Long> matchedUserIds = kw == null ? Set.of() : findUserIdsByKeyword(kw);
        List<Long> msgSessionIds = kw == null ? List.of() : safeSelectSessionIdsByMessage(kw);

        QueryWrapper<MaSession> countQw = new QueryWrapper<MaSession>()
            .select("COUNT(DISTINCT user_id) AS \"cnt\"")
            .isNotNull("user_id");
        applyUserGroupKeyword(countQw, kw, matchedUserIds, msgSessionIds);
        List<Map<String, Object>> countRows = sessionMapper.selectMaps(countQw);
        long totalUsers = countRows.isEmpty() ? 0L : Convert.toLong(countRows.getFirst().get("cnt"), 0L);
        if (totalUsers == 0L) {
            return PageResult.build(List.of(), 0L);
        }

        int pageNum = pageQuery != null && pageQuery.getPageNum() != null && pageQuery.getPageNum() > 0
            ? pageQuery.getPageNum() : 1;
        int pageSize = pageQuery != null && pageQuery.getPageSize() != null && pageQuery.getPageSize() > 0
            ? Math.min(pageQuery.getPageSize(), 100) : 30;
        long offset = (long) (pageNum - 1) * pageSize;

        QueryWrapper<MaSession> groupQw = new QueryWrapper<MaSession>()
            .select("user_id AS \"userId\"", "COUNT(*) AS \"sessionCount\"", "MAX(last_active_time) AS \"lastActiveTime\"")
            .isNotNull("user_id");
        applyUserGroupKeyword(groupQw, kw, matchedUserIds, msgSessionIds);
        groupQw.groupBy("user_id")
            .orderByDesc("MAX(last_active_time)", "user_id")
            .last("LIMIT " + pageSize + " OFFSET " + offset);

        List<Map<String, Object>> rows = sessionMapper.selectMaps(groupQw);
        if (rows.isEmpty()) {
            return PageResult.build(List.of(), totalUsers);
        }

        Set<Long> pageUserIds = rows.stream()
            .map(row -> Convert.toLong(row.get("userId")))
            .filter(Objects::nonNull)
            .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<Long, UserDTO> userMap = loadUserMap(pageUserIds);

        List<MaAdminSessionUserGroupVo> result = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            Long uid = Convert.toLong(row.get("userId"));
            if (uid == null) { continue; }
            MaAdminSessionUserGroupVo vo = new MaAdminSessionUserGroupVo();
            vo.setUserId(uid);
            UserDTO user = userMap.get(uid);
            vo.setUserName(user != null ? user.getUserName() : "");
            vo.setNickName(user != null ? user.getNickName() : "");
            vo.setSessionCount(Convert.toLong(row.get("sessionCount"), 0L));
            vo.setLastActiveTime(toLocalDateTime(row.get("lastActiveTime")));
            vo.setMatchedByUser(kw != null && matchedUserIds.contains(uid));
            result.add(vo);
        }
        return PageResult.build(result, totalUsers);
    }

    @Override
    public MaAdminSessionDetailVo queryDetail(Long id) {
        if (id == null) {
            throw new ServiceException("会话ID不能为空");
        }
        MaSession session = sessionMapper.selectById(id);
        if (session == null) {
            throw new ServiceException("会话不存在或已删除", 404);
        }
        MaAdminSessionVo sessionVo = enrichSessions(List.of(session)).getFirst();
        List<MaMessageVo> messages = messageMapper.selectVoList(QueryBuilder.lambda(MaMessage.class)
            .eq(MaMessage::getSessionId, id).orderByAsc(MaMessage::getId).build());
        List<MaExecutionTraceVo> traces = traceMapper.selectVoList(QueryBuilder.lambda(MaExecutionTrace.class)
            .eq(MaExecutionTrace::getSessionId, id).orderByAsc(MaExecutionTrace::getStartedAtMs)
            .orderByAsc(MaExecutionTrace::getId).build());
        List<MaSessionFileVo> files = fileMapper.selectVoList(QueryBuilder.lambda(MaSessionFile.class)
            .eq(MaSessionFile::getSessionId, id).orderByAsc(MaSessionFile::getId).build());
        return new MaAdminSessionDetailVo(sessionVo, messages, traces, files);
    }

    @Override
    public void downloadFile(Long fileId, HttpServletResponse response) {
        IMaSessionFileService fileService = fileServiceProvider.getIfAvailable();
        if (fileService == null) {
            throw new ServiceException("文件服务不可用");
        }
        fileService.downloadForAdmin(fileId, response);
    }

    @Override
    public void previewPdfFile(Long fileId, HttpServletResponse response) {
        IMaSessionFileService fileService = fileServiceProvider.getIfAvailable();
        if (fileService == null) {
            throw new ServiceException("文件服务不可用");
        }
        fileService.previewPdfForAdmin(fileId, response);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int deleteByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            throw new ServiceException("请选择需要删除的会话");
        }
        List<MaSession> sessions = sessionMapper.selectByIds(ids);
        if (sessions.isEmpty()) {
            throw new ServiceException("会话不存在或已删除", 404);
        }
        for (MaSession s : sessions) {
            if ("RUNNING".equals(s.getSandboxStatus())) {
                throw new ServiceException("会话「" + StringUtils.blankToDefault(s.getTitle(), s.getId().toString()) + "」正在执行中，请等待结束后再删除");
            }
        }
        return sessionMapper.deleteByIds(sessions.stream().map(MaSession::getId).toList());
    }

    private List<MaAdminSessionVo> enrichSessions(List<MaSession> sessions) {
        List<Long> sessionIds = sessions.stream().map(MaSession::getId).toList();
        Set<Long> userIds = sessions.stream().map(MaSession::getUserId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> agentIds = sessions.stream().map(MaSession::getMainAgentId).filter(Objects::nonNull).collect(Collectors.toSet());

        Map<Long, Map<String, Object>> msgStats = new HashMap<>();
        for (Map<String, Object> row : messageMapper.selectMaps(new QueryWrapper<MaMessage>()
            .select("session_id AS \"sessionId\"", "COUNT(*) AS \"messageCount\"",
                "SUM(prompt_tokens) AS \"promptTokens\"", "SUM(completion_tokens) AS \"completionTokens\"")
            .in("session_id", sessionIds).groupBy("session_id"))) {
            Long sid = Convert.toLong(row.get("sessionId"));
            if (sid != null) { msgStats.put(sid, row); }
        }

        Map<Long, UserDTO> userMap = loadUserMap(userIds);

        Map<Long, String> agentNames = agentIds.isEmpty() ? Map.of() : agentMapper.selectList(QueryBuilder.lambda(MaAgent.class)
            .select(MaAgent::getId, MaAgent::getAgentName).in(MaAgent::getId, agentIds).build())
            .stream().collect(Collectors.toMap(MaAgent::getId, MaAgent::getAgentName, (a, b) -> a));

        List<MaAdminSessionVo> result = new ArrayList<>(sessions.size());
        for (MaSession s : sessions) {
            MaAdminSessionVo vo = new MaAdminSessionVo();
            vo.setId(s.getId());
            vo.setSessionKey(s.getSessionKey());
            vo.setUserId(s.getUserId());
            UserDTO user = userMap.get(s.getUserId());
            vo.setUserName(user != null ? user.getUserName() : "");
            vo.setNickName(user != null ? user.getNickName() : "");
            vo.setDeptId(s.getDeptId());
            vo.setMainAgentId(s.getMainAgentId());
            vo.setMainAgentName(agentNames.getOrDefault(s.getMainAgentId(), s.getMainAgentId() == null ? "" : String.valueOf(s.getMainAgentId())));
            vo.setTitle(s.getTitle());
            vo.setGroupName(s.getGroupName());
            vo.setIncognito(StringUtils.blankToDefault(s.getIncognito(), "0"));
            vo.setSandboxStatus(s.getSandboxStatus());
            Map<String, Object> stat = msgStats.getOrDefault(s.getId(), Map.of());
            long prompt = Convert.toLong(stat.get("promptTokens"), 0L);
            long completion = Convert.toLong(stat.get("completionTokens"), 0L);
            vo.setMessageCount(Convert.toLong(stat.get("messageCount"), 0L));
            vo.setPromptTokens(prompt);
            vo.setCompletionTokens(completion);
            vo.setTotalTokens(prompt + completion);
            vo.setLastActiveTime(s.getLastActiveTime());
            vo.setCreateTime(s.getCreateTime());
            result.add(vo);
        }
        return result;
    }

    private Set<Long> findUserIdsByKeyword(String keyword) {
        Set<Long> matchedUserIds = new LinkedHashSet<>();
        if (keyword.matches("\\d{1,19}")) {
            try { matchedUserIds.add(Long.parseLong(keyword)); } catch (NumberFormatException ignored) { }
        }
        try {
            List<Long> found = sessionMapper.selectUserIdsByKeyword(keyword);
            if (found != null) { matchedUserIds.addAll(found); }
        } catch (Exception e) {
            log.debug("按用户名检索 sys_user 跳过: {}", e.getClass().getSimpleName());
        }
        return matchedUserIds;
    }

    private List<Long> safeSelectSessionIdsByMessage(String keyword) {
        List<Long> ids = sessionMapper.selectSessionIdsByMessageKeyword(keyword);
        return ids == null ? List.of() : ids;
    }

    private static void applyUserGroupKeyword(
        QueryWrapper<MaSession> qw,
        String kw,
        Set<Long> matchedUserIds,
        List<Long> msgSessionIds
    ) {
        if (kw == null) { return; }
        qw.and(w -> {
            w.like("title", kw).or().like("session_key", kw);
            if (!matchedUserIds.isEmpty()) {
                w.or().in("user_id", matchedUserIds);
            }
            if (!msgSessionIds.isEmpty()) {
                w.or().in("id", msgSessionIds);
            }
        });
    }

    private Map<Long, UserDTO> loadUserMap(Set<Long> userIds) {
        Map<Long, UserDTO> userMap = new HashMap<>();
        UserService userService = userServiceProvider.getIfAvailable();
        if (userService != null && !userIds.isEmpty()) {
            try {
                List<UserDTO> users = userService.selectListByIds(userIds);
                if (users != null) {
                    users.forEach(u -> userMap.put(u.getUserId(), u));
                }
            } catch (Exception e) {
                log.debug("批量查询用户信息失败: {}", e.getClass().getSimpleName());
            }
        }
        return userMap;
    }

    private static LocalDateTime toLocalDateTime(Object value) {
        if (value == null) { return null; }
        if (value instanceof LocalDateTime ldt) { return ldt; }
        if (value instanceof Timestamp ts) { return ts.toLocalDateTime(); }
        return Convert.toLocalDateTime(value);
    }

    private static LocalDateTime parseTime(String raw, boolean endOfDay) {
        if (StringUtils.isBlank(raw)) { return null; }
        String trimmed = raw.strip();
        try {
            if (trimmed.length() == 10) {
                LocalDate d = LocalDate.parse(trimmed);
                return endOfDay ? d.atTime(23, 59, 59) : d.atStartOfDay();
            }
            return LocalDateTime.parse(trimmed, DATE_TIME_FMT);
        } catch (DateTimeParseException e) {
            throw new ServiceException("时间格式非法，请使用 yyyy-MM-dd 或 yyyy-MM-dd HH:mm:ss");
        }
    }
}
