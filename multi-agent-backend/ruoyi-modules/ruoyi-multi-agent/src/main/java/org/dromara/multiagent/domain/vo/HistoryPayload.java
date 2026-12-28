package org.dromara.multiagent.domain.vo;

import java.util.List;
import java.util.Map;

/** 发给网关的压缩摘要与尚未归并的历史消息。 */
public record HistoryPayload(String compactedSummary, List<Map<String, Object>> history) {
}
