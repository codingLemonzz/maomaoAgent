package org.dromara.multiagent.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import org.dromara.common.encrypt.annotation.EncryptField;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.io.Serial;
import java.math.BigDecimal;

/** ma_model 模型配置。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ma_model")
public class MaModel extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键ID */
    @TableId
    private Long id;

    /** 网关使用的唯一模型编码 */
    private String modelCode;

    /** 模型显示名称 */
    private String modelName;

    /** 模型提供商 */
    private String provider;

    /** 独立服务地址，留空沿用网关配置 */
    private String baseUrl;

    /** 仅在调用内网网关时使用的独立密钥 */
    @EncryptField
    @JsonIgnore
    @ToString.Exclude
    private String apiKeyEnc;

    /** 上下文窗口大小 */
    private Integer contextWindow;

    /** 输入 Token 单价（元/百万 Token） */
    private BigDecimal inputPricePerMillion;

    /** 输出 Token 单价（元/百万 Token） */
    private BigDecimal outputPricePerMillion;

    /** 缓存读取 Token 单价（元/百万 Token） */
    private BigDecimal cacheReadPricePerMillion;

    /** 计费币种（默认 CNY） */
    private String currency;

    /** 显示顺序 */
    private Integer sortOrder;

    /** 默认模型（1是 0否） */
    private String isDefault;

    /** 可见范围 */
    private String scopeType;

    /** 状态（0正常 1停用） */
    private String status;

    /** 删除标志（0正常 1删除） */
    @TableLogic
    private String delFlag;

    /** 备注 */
    private String remark;
}
