package org.dromara.multiagent.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Map;

/** Agent 与 Skill 配置版本快照视图。 */
@Data
public class MaResourceVersionVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String id;
    private String resourceType;
    private String resourceId;
    private Integer versionNo;
    private String versionLabel;
    private String snapshotJson;
    private Map<String, Object> snapshot;
    private String changeSummary;
    private String createBy;
    private String operatorName;
    private String createTime;
}
