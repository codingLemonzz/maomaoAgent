package org.dromara.multiagent.service;

import org.dromara.multiagent.domain.vo.MaDashboardOverviewVo;

/** 管理后台运营统计服务。 */
public interface IMaDashboardService {

    /** 查询累计指标及近 days 天趋势；默认 14 天，限制在 7～30 天。 */
    MaDashboardOverviewVo overview(Integer days);
}
