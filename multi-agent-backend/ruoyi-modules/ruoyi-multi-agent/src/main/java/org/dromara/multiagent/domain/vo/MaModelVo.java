package org.dromara.multiagent.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaModel;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 模型管理视图，不包含密钥。 */
@Data
@AutoMapper(target = MaModel.class)
public class MaModelVo implements Serializable {

    /** 主键ID */
    private Long id;

    /** 模型编码 */
    private String modelCode;

    /** 模型显示名称 */
    private String modelName;

    /** 模型提供商 */
    private String provider;

    /** 独立服务地址 */
    private String baseUrl;

    /** 是否配置了独立密钥 */
    private Boolean hasApiKey;

    /** 上下文窗口大小 */
    private Integer contextWindow;

    /** 输入 Token 单价（元/百万 Token） */
    private BigDecimal inputPricePerMillion;

    /** 输出 Token 单价（元/百万 Token） */
    private BigDecimal outputPricePerMillion;

    /** 缓存读取 Token 单价（元/百万 Token） */
    private BigDecimal cacheReadPricePerMillion;

    /** 计费币种 */
    private String currency;

    /** 显示顺序 */
    private Integer sortOrder;

    /** 是否默认模型 */
    private String isDefault;

    /** 可见范围 */
    private String scopeType;

    /** 状态（0正常 1停用） */
    private String status;

    /** 备注 */
    private String remark;

    /** 创建时间 */
    private LocalDateTime createTime;

    /** 更新时间 */
    private LocalDateTime updateTime;
}
