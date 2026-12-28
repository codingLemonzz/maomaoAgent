package org.dromara.multiagent.domain.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/** 管理员反馈与 Badcase 汇总指标视图。 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MaFeedbackStatsVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private long totalCount;
    private long totalUp;
    private long totalDown;
    private long openBadcase;
    private long resolvedBadcase;
    private long ignoredBadcase;
    private double satisfactionRate;
    private List<ReasonTagCount> topReasons;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ReasonTagCount implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        private String tag;
        private long count;
    }
}
