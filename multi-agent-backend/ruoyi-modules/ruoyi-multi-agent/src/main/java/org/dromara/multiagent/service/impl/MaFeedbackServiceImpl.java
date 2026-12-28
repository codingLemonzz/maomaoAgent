package org.dromara.multiagent.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.multiagent.domain.MaMessage;
import org.dromara.multiagent.domain.MaMessageFeedback;
import org.dromara.multiagent.domain.MaSession;
import org.dromara.multiagent.domain.bo.MaFeedbackHandleBo;
import org.dromara.multiagent.domain.bo.MaFeedbackQueryBo;
import org.dromara.multiagent.domain.bo.MaFeedbackSubmitBo;
import org.dromara.multiagent.domain.vo.MaFeedbackStatsVo;
import org.dromara.multiagent.domain.vo.MaFeedbackVo;
import org.dromara.multiagent.mapper.MaMessageFeedbackMapper;
import org.dromara.multiagent.mapper.MaMessageMapper;
import org.dromara.multiagent.mapper.MaSessionMapper;
import org.dromara.multiagent.service.IMaFeedbackService;
import org.dromara.multiagent.service.IMaSessionService;
import org.dromara.system.api.DeptService;
import org.dromara.system.api.UserService;
import org.dromara.system.api.domain.UserDTO;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** AI 回答评价（👍/👎）与 Badcase 收集闭环实现。 */
@Slf4j
@RequiredArgsConstructor
@Service
public class MaFeedbackServiceImpl implements IMaFeedbackService {

    private static final DateTimeFormatter DATE_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Set<String> VALID_RATINGS = Set.of("UP", "DOWN", "NONE");
    private static final Set<String> VALID_STATUSES = Set.of("OPEN", "RESOLVED", "IGNORED");

    private final MaMessageFeedbackMapper feedbackMapper;
    private final MaMessageMapper messageMapper;
    private final MaSessionMapper sessionMapper;
    private final IMaSessionService sessionService;
    private final ObjectProvider<UserService> userServiceProvider;
    private final ObjectProvider<DeptService> deptServiceProvider;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MaFeedbackVo submit(MaFeedbackSubmitBo bo) {
        Long userId = LoginHelper.getUserId();
        if (userId == null) {
            throw new ServiceException("请先登录");
        }
        String rating = bo.getRating() == null ? "" : bo.getRating().strip().toUpperCase(Locale.ROOT);
        if (!VALID_RATINGS.contains(rating)) {
            throw new ServiceException("不支持的评价类型");
        }
        MaMessage message = messageMapper.selectById(bo.getMessageId());
        if (message == null || !userId.equals(message.getUserId()) || !"ASSISTANT".equals(message.getRole())) {
            throw new ServiceException("仅支持对本人会话中的 AI 回答进行评价");
        }
        MaSession session = sessionService.requireOwned(message.getSessionId());
        MaMessageFeedback existing = feedbackMapper.selectOne(QueryBuilder.lambda(MaMessageFeedback.class)
            .eq(MaMessageFeedback::getMessageId, message.getId())
            .eq(MaMessageFeedback::getUserId, userId).build());

        if ("NONE".equals(rating)) {
            if (existing != null) {
                feedbackMapper.deleteById(existing.getId());
            }
            return null;
        }

        String joinedTags = "";
        if ("DOWN".equals(rating) && bo.getReasonTags() != null && !bo.getReasonTags().isEmpty()) {
            joinedTags = bo.getReasonTags().stream()
                .filter(StringUtils::isNotBlank)
                .map(s -> s.strip().replace(",", " "))
                .distinct()
                .limit(8)
                .collect(Collectors.joining(","));
            if (joinedTags.length() > 250) {
                joinedTags = joinedTags.substring(0, 250);
            }
        }
        String comment = "DOWN".equals(rating) && bo.getComment() != null ? bo.getComment().strip() : "";
        if (comment.length() > 1000) {
            comment = comment.substring(0, 1000);
        }
        LocalDateTime now = LocalDateTime.now();
        if (existing == null) {
            MaMessageFeedback entity = new MaMessageFeedback();
            entity.setSessionId(session.getId());
            entity.setMessageId(message.getId());
            entity.setUserId(userId);
            entity.setDeptId(session.getDeptId());
            entity.setRating(rating);
            entity.setReasonTags(joinedTags);
            entity.setComment(comment);
            entity.setStatus("DOWN".equals(rating) ? "OPEN" : "RESOLVED");
            entity.setHandleNote("");
            entity.setCreateTime(now);
            entity.setUpdateTime(now);
            feedbackMapper.insert(entity);
            return toSimpleVo(entity);
        } else {
            existing.setRating(rating);
            existing.setReasonTags(joinedTags);
            existing.setComment(comment);
            existing.setStatus("DOWN".equals(rating) ? "OPEN" : "RESOLVED");
            existing.setUpdateTime(now);
            feedbackMapper.updateById(existing);
            return toSimpleVo(existing);
        }
    }

    @Override
    public List<MaFeedbackVo> listBySession(Long sessionId) {
        MaSession session = sessionService.requireOwned(sessionId);
        return feedbackMapper.selectList(QueryBuilder.lambda(MaMessageFeedback.class)
            .eq(MaMessageFeedback::getSessionId, session.getId())
            .eq(MaMessageFeedback::getUserId, session.getUserId())
            .orderByAsc(MaMessageFeedback::getCreateTime).build())
            .stream().map(this::toSimpleVo).toList();
    }

    @Override
    public MaFeedbackStatsVo queryStats(MaFeedbackQueryBo query) {
        LambdaQueryWrapper<MaMessageFeedback> qw = buildAdminQuery(query, true);
        if (qw == null) {
            return new MaFeedbackStatsVo(0, 0, 0, 0, 0, 0, 0.0, List.of());
        }
        List<MaMessageFeedback> all = feedbackMapper.selectList(qw);
        long totalUp = 0;
        long totalDown = 0;
        long openBadcase = 0;
        long resolvedBadcase = 0;
        long ignoredBadcase = 0;
        Map<String, Long> tagCounts = new LinkedHashMap<>();
        for (MaMessageFeedback item : all) {
            if ("UP".equals(item.getRating())) {
                totalUp++;
            } else if ("DOWN".equals(item.getRating())) {
                totalDown++;
                if ("RESOLVED".equals(item.getStatus())) { resolvedBadcase++; }
                else if ("IGNORED".equals(item.getStatus())) { ignoredBadcase++; }
                else { openBadcase++; }
                for (String tag : parseTags(item.getReasonTags())) {
                    tagCounts.merge(tag, 1L, Long::sum);
                }
            }
        }
        long total = totalUp + totalDown;
        double rate = total == 0 ? 0.0 : Math.round(totalUp * 1000.0 / total) / 10.0;
        List<MaFeedbackStatsVo.ReasonTagCount> topReasons = tagCounts.entrySet().stream()
            .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
            .limit(8)
            .map(e -> new MaFeedbackStatsVo.ReasonTagCount(e.getKey(), e.getValue()))
            .toList();
        return new MaFeedbackStatsVo(total, totalUp, totalDown, openBadcase, resolvedBadcase, ignoredBadcase, rate, topReasons);
    }

    @Override
    public PageResult<MaFeedbackVo> queryPageList(MaFeedbackQueryBo query, PageQuery pageQuery) {
        LambdaQueryWrapper<MaMessageFeedback> qw = buildAdminQuery(query, false);
        if (qw == null) {
            return PageResult.build(List.of(), 0L);
        }
        qw.orderByDesc(MaMessageFeedback::getCreateTime).orderByDesc(MaMessageFeedback::getId);
        Page<MaMessageFeedback> page = feedbackMapper.selectPage(pageQuery == null ? new Page<>(1, 20) : pageQuery.build(), qw);
        if (page.getRecords().isEmpty()) {
            return PageResult.build(List.of(), page.getTotal());
        }
        return PageResult.build(enrichRecords(page.getRecords()), page.getTotal());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MaFeedbackVo handle(Long id, MaFeedbackHandleBo bo) {
        MaMessageFeedback entity = id == null ? null : feedbackMapper.selectById(id);
        if (entity == null) {
            throw new ServiceException("反馈记录不存在", 404);
        }
        String status = bo.getStatus() == null ? "" : bo.getStatus().strip().toUpperCase(Locale.ROOT);
        if (!VALID_STATUSES.contains(status)) {
            throw new ServiceException("不支持的处理状态");
        }
        entity.setStatus(status);
        entity.setHandleNote(bo.getHandleNote() == null ? "" : bo.getHandleNote().strip());
        entity.setHandledBy(LoginHelper.getUserId());
        entity.setHandledTime(LocalDateTime.now());
        entity.setUpdateTime(LocalDateTime.now());
        feedbackMapper.updateById(entity);
        return enrichRecords(List.of(entity)).getFirst();
    }

    private LambdaQueryWrapper<MaMessageFeedback> buildAdminQuery(MaFeedbackQueryBo query, boolean ignoreRatingStatus) {
        LambdaQueryWrapper<MaMessageFeedback> qw = new LambdaQueryWrapper<>();
        if (query == null) { return qw; }
        if (!ignoreRatingStatus && StringUtils.isNotBlank(query.getRating())) {
            qw.eq(MaMessageFeedback::getRating, query.getRating().strip().toUpperCase(Locale.ROOT));
        }
        if (!ignoreRatingStatus && StringUtils.isNotBlank(query.getStatus())) {
            qw.eq(MaMessageFeedback::getStatus, query.getStatus().strip().toUpperCase(Locale.ROOT));
        }
        if (StringUtils.isNotBlank(query.getReasonTag())) {
            qw.like(MaMessageFeedback::getReasonTags, query.getReasonTag().strip());
        }
        if (query.getUserId() != null) {
            qw.eq(MaMessageFeedback::getUserId, query.getUserId());
        }
        if (StringUtils.isNotBlank(query.getUserKeyword())) {
            Set<Long> matched = findUserIdsByKeyword(query.getUserKeyword().strip());
            if (matched.isEmpty()) { return null; }
            qw.in(MaMessageFeedback::getUserId, matched);
        }
        LocalDate begin = parseDate(query.getBeginDate());
        LocalDate end = parseDate(query.getEndDate());
        if (begin != null) { qw.ge(MaMessageFeedback::getCreateTime, begin.atStartOfDay()); }
        if (end != null) { qw.le(MaMessageFeedback::getCreateTime, end.atTime(LocalTime.MAX)); }
        return qw;
    }

    private List<MaFeedbackVo> enrichRecords(List<MaMessageFeedback> records) {
        Set<Long> userIds = new HashSet<>();
        Set<Long> sessionIds = new HashSet<>();
        Set<Long> messageIds = new HashSet<>();
        for (MaMessageFeedback r : records) {
            if (r.getUserId() != null) { userIds.add(r.getUserId()); }
            if (r.getHandledBy() != null) { userIds.add(r.getHandledBy()); }
            if (r.getSessionId() != null) { sessionIds.add(r.getSessionId()); }
            if (r.getMessageId() != null) { messageIds.add(r.getMessageId()); }
        }
        Map<Long, UserDTO> userMap = loadUserMap(userIds);
        Set<Long> deptIds = new HashSet<>();
        for (MaMessageFeedback r : records) {
            UserDTO user = userMap.get(r.getUserId());
            Long did = r.getDeptId() != null ? r.getDeptId() : (user == null ? null : user.getDeptId());
            if (did != null && did > 0) { deptIds.add(did); }
        }
        Map<Long, String> deptNames = loadDeptNameMap(deptIds);
        Map<Long, String> sessionTitles = sessionIds.isEmpty() ? Map.of() : sessionMapper.selectList(
            new LambdaQueryWrapper<MaSession>().select(MaSession::getId, MaSession::getTitle).in(MaSession::getId, sessionIds))
            .stream().collect(Collectors.toMap(MaSession::getId, s -> StringUtils.blankToDefault(s.getTitle(), "未命名会话"), (a, b) -> a));

        Map<Long, List<MaMessage>> sessionMessages = new HashMap<>();
        if (!sessionIds.isEmpty()) {
            messageMapper.selectList(new LambdaQueryWrapper<MaMessage>()
                .select(MaMessage::getId, MaMessage::getSessionId, MaMessage::getRole, MaMessage::getContent, MaMessage::getCreateTime)
                .in(MaMessage::getSessionId, sessionIds)
                .orderByAsc(MaMessage::getCreateTime).orderByAsc(MaMessage::getId))
                .forEach(m -> sessionMessages.computeIfAbsent(m.getSessionId(), k -> new ArrayList<>()).add(m));
        }

        List<MaFeedbackVo> result = new ArrayList<>(records.size());
        for (MaMessageFeedback r : records) {
            MaFeedbackVo vo = toSimpleVo(r);
            UserDTO user = userMap.get(r.getUserId());
            vo.setUserName(user != null ? StringUtils.blankToDefault(user.getUserName(), "") : "");
            vo.setNickName(user != null ? StringUtils.blankToDefault(user.getNickName(), vo.getUserName()) : ("用户 #" + r.getUserId()));
            Long did = r.getDeptId() != null ? r.getDeptId() : (user == null ? null : user.getDeptId());
            vo.setDeptName(did == null || did <= 0 ? "未分配部门" : deptNames.getOrDefault(did, "部门 #" + did));
            vo.setSessionTitle(sessionTitles.getOrDefault(r.getSessionId(), "会话 #" + r.getSessionId()));
            if (r.getHandledBy() != null) {
                UserDTO handler = userMap.get(r.getHandledBy());
                vo.setHandlerNickName(handler != null ? StringUtils.blankToDefault(handler.getNickName(), handler.getUserName()) : ("用户 #" + r.getHandledBy()));
            }
            List<MaMessage> msgs = sessionMessages.getOrDefault(r.getSessionId(), List.of());
            String question = "";
            String answer = "";
            for (int i = 0; i < msgs.size(); i++) {
                MaMessage m = msgs.get(i);
                if (Objects.equals(m.getId(), r.getMessageId())) {
                    answer = StringUtils.blankToDefault(m.getContent(), "");
                    for (int j = i - 1; j >= 0; j--) {
                        if ("USER".equals(msgs.get(j).getRole())) {
                            question = StringUtils.blankToDefault(msgs.get(j).getContent(), "");
                            break;
                        }
                    }
                    break;
                }
            }
            vo.setUserQuestion(question);
            vo.setAssistantContent(answer);
            result.add(vo);
        }
        return result;
    }

    private MaFeedbackVo toSimpleVo(MaMessageFeedback entity) {
        MaFeedbackVo vo = new MaFeedbackVo();
        vo.setId(entity.getId() == null ? "" : String.valueOf(entity.getId()));
        vo.setSessionId(entity.getSessionId() == null ? "" : String.valueOf(entity.getSessionId()));
        vo.setMessageId(entity.getMessageId() == null ? "" : String.valueOf(entity.getMessageId()));
        vo.setUserId(entity.getUserId() == null ? "" : String.valueOf(entity.getUserId()));
        vo.setRating(entity.getRating());
        vo.setReasonTags(parseTags(entity.getReasonTags()));
        vo.setComment(StringUtils.blankToDefault(entity.getComment(), ""));
        vo.setStatus(StringUtils.blankToDefault(entity.getStatus(), "OPEN"));
        vo.setHandleNote(StringUtils.blankToDefault(entity.getHandleNote(), ""));
        vo.setHandledBy(entity.getHandledBy() == null ? "" : String.valueOf(entity.getHandledBy()));
        vo.setHandledTime(entity.getHandledTime() == null ? "" : entity.getHandledTime().format(DATE_TIME_FMT));
        vo.setCreateTime(entity.getCreateTime() == null ? "" : entity.getCreateTime().format(DATE_TIME_FMT));
        vo.setUpdateTime(entity.getUpdateTime() == null ? "" : entity.getUpdateTime().format(DATE_TIME_FMT));
        return vo;
    }

    private List<String> parseTags(String raw) {
        if (StringUtils.isBlank(raw)) { return List.of(); }
        return Arrays.stream(raw.split(","))
            .map(String::strip)
            .filter(StringUtils::isNotBlank)
            .toList();
    }

    private LocalDate parseDate(String raw) {
        if (StringUtils.isBlank(raw)) { return null; }
        try {
            return LocalDate.parse(raw.strip().substring(0, Math.min(10, raw.strip().length())));
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private Set<Long> findUserIdsByKeyword(String keyword) {
        Set<Long> matched = new LinkedHashSet<>();
        if (keyword.matches("\\d+")) {
            try { matched.add(Long.parseLong(keyword)); } catch (NumberFormatException ignored) { }
        }
        Set<Long> allUids = feedbackMapper.selectList(new LambdaQueryWrapper<MaMessageFeedback>().select(MaMessageFeedback::getUserId))
            .stream().map(MaMessageFeedback::getUserId).filter(Objects::nonNull).collect(Collectors.toSet());
        if (allUids.isEmpty()) { return matched; }
        String lower = keyword.toLowerCase(Locale.ROOT);
        for (UserDTO user : loadUserMap(allUids).values()) {
            boolean hit = (user.getNickName() != null && user.getNickName().toLowerCase(Locale.ROOT).contains(lower))
                || (user.getUserName() != null && user.getUserName().toLowerCase(Locale.ROOT).contains(lower));
            if (hit) { matched.add(user.getUserId()); }
        }
        return matched;
    }

    private Map<Long, UserDTO> loadUserMap(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) { return Map.of(); }
        UserService userService = userServiceProvider.getIfAvailable();
        if (userService == null) { return Map.of(); }
        try {
            List<UserDTO> users = userService.selectListByIds(userIds);
            return users == null ? Map.of() : users.stream().filter(u -> u.getUserId() != null)
                .collect(Collectors.toMap(UserDTO::getUserId, Function.identity(), (a, b) -> a));
        } catch (Exception e) {
            log.debug("批量查询反馈用户失败: {}", e.getClass().getSimpleName());
            return Map.of();
        }
    }

    private Map<Long, String> loadDeptNameMap(Collection<Long> deptIds) {
        if (deptIds == null || deptIds.isEmpty()) { return Map.of(); }
        DeptService deptService = deptServiceProvider.getIfAvailable();
        if (deptService == null) { return Map.of(); }
        try {
            Map<Long, String> names = deptService.selectDeptNamesByIds(deptIds);
            return names == null ? Map.of() : names;
        } catch (Exception e) {
            log.debug("批量查询反馈部门名称失败: {}", e.getClass().getSimpleName());
            return Map.of();
        }
    }
}
