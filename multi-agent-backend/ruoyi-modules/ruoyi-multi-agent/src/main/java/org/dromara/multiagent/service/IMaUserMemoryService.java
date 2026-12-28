package org.dromara.multiagent.service;

import org.dromara.multiagent.domain.MaSession;
import org.dromara.multiagent.domain.bo.*;
import org.dromara.multiagent.domain.vo.*;
import java.util.List;

/** 个人记忆服务。userId 参数只能来自 LoginHelper 或已验签的 InternalUserClaims。 */
public interface IMaUserMemoryService {
    /** 列出本人未删除记忆。 */
    List<MaUserMemoryVo> queryList(Long userId, MaUserMemoryBo bo);
    /** 获取设置，无记录时默认开启。 */
    MaUserMemorySettingVo getSetting(Long userId);
    /** 部分更新本人设置。 */
    MaUserMemorySettingVo updateSetting(Long userId, MaUserMemorySettingBo bo);
    /** 选取常驻记忆并按ID稳定排序，限制条数与提示词字符预算。 */
    List<MaUserMemoryVo> loadCoreMemoriesForPrompt(Long userId);
    /** 关键词相关性检索并批量递增召回计数。 */
    List<MaUserMemoryVo> searchInternal(Long userId, String query, String category, int limit);
    /** 校验已验签身份的会话归属、非无痕及记忆总开关。 */
    MaSession requireMemoryAccess(InternalUserClaims claims);
    /** 再次检查当前设置及会话状态是否允许自动学习。 */
    boolean isExtractionEnabled(InternalUserClaims claims);
    /** 加载最多60条核心/最近记忆供自动抽取去重。 */
    List<MaUserMemoryVo> loadMemoriesForExtraction(Long userId);
    /** 执行可信来源的 ADD/UPDATE/DELETE；新增幂等命中时返回null并回填BO的ID。 */
    MaUserMemoryAuditVo changeMemory(String action, MaUserMemoryBo bo, Long userId, Long deptId,
                                   String sourceType, Long sourceSessionId);
    /** 快速切换置顶，置顶自动进入CORE。 */
    MaUserMemoryAuditVo togglePin(Long id, Long userId);
    /** 清空本人记忆，每条删除均留下审计。 */
    int clear(Long userId);
    /** 最近50条本人变更。 */
    List<MaUserMemoryAuditVo> queryAudits(Long userId);
    /** 回滚本人历史 ADD/UPDATE/DELETE 变更并追加ROLLBACK审计。 */
    MaUserMemoryAuditVo rollbackAudit(Long auditId, Long userId);
    /** 逐条校验高置信度候选，每轮最多应用3条，身份与来源会话只取可信claims。 */
    List<MaUserMemoryAuditVo> applyExtractedOperations(InternalUserClaims claims, List<MaMemoryExtractOperationBo> operations);
}
