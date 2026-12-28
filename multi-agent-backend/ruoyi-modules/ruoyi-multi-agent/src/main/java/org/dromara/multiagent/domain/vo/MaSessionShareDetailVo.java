package org.dromara.multiagent.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/** 企业内只读分享页面详情视图。 */
@Data
public class MaSessionShareDetailVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private MaSessionShareVo share;
    private String ownerNickName;
    private String agentName;
    private List<MaMessageVo> messages;
    private List<MaSessionFileVo> files;
}
