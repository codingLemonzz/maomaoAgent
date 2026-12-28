package org.dromara.multiagent.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/** ma_resource_version Agent 与 Skill 配置版本快照实体。 */
@Data
@TableName("ma_resource_version")
public class MaResourceVersion implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId
    private Long id;

    private String resourceType;

    private Long resourceId;

    private Integer versionNo;

    private String versionLabel;

    private String snapshotJson;

    private String changeSummary;

    private Long createBy;

    private LocalDateTime createTime;
}
