package org.dromara.multiagent.domain.vo;

/** 网关 SSE 帧；data 保留原始 JSON，支持多行 data。 */
public record GatewaySseEvent(String id, String event, String data) {
}
