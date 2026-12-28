package org.dromara.multiagent.service;

import org.dromara.multiagent.domain.MaAgent;
import org.dromara.multiagent.domain.MaSkill;
import org.dromara.multiagent.domain.vo.MaResourceVersionVo;

import java.util.List;

/** Agent 与 Skill 配置版本快照及一键回滚服务。 */
public interface IMaResourceVersionService {

    /** 记录 Agent 配置快照（内容未变更时自动跳过）。 */
    void recordAgentSnapshot(MaAgent agent, String changeSummary);

    /** 记录 Skill 配置快照（内容未变更时自动跳过）。 */
    void recordSkillSnapshot(MaSkill skill, String changeSummary);

    /** 查询指定资源的版本历史列表（按版本号倒序）。 */
    List<MaResourceVersionVo> listVersions(String resourceType, Long resourceId);

    /** 将指定 Agent 或 Skill 一键回滚至目标版本，并记录一条回滚快照。 */
    MaResourceVersionVo rollback(String resourceType, Long resourceId, Long versionId);
}
