package org.dromara.multiagent.domain.bo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.linpeilie.annotations.AutoMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.Data;
import lombok.ToString;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;
import org.dromara.multiagent.domain.MaModel;

import java.io.Serializable;
import java.math.BigDecimal;
import java.net.URI;
import java.util.List;

/** 模型写入及查询参数。 */
@Data
@AutoMapper(target = MaModel.class, reverseConvertGenerate = false)
public class MaModelBo implements Serializable {

    /** 主键ID */
    @NotNull(groups = EditGroup.class)
    private Long id;

    /** 模型编码，不允许空白字符 */
    @NotBlank(groups = AddGroup.class)
    @Size(min = 1, max = 100, groups = {AddGroup.class, EditGroup.class})
    @Pattern(regexp = "(?U)\\S+", groups = {AddGroup.class, EditGroup.class})
    private String modelCode;

    /** 模型显示名称 */
    @NotBlank(groups = AddGroup.class)
    @Size(max = 100, groups = {AddGroup.class, EditGroup.class})
    @Pattern(regexp = "(?sU).*\\S.*", groups = EditGroup.class)
    private String modelName;

    /** 模型提供商 */
    @Size(max = 64, groups = {AddGroup.class, EditGroup.class})
    private String provider;

    /** 独立服务地址 */
    @Size(max = 500, groups = {AddGroup.class, EditGroup.class})
    private String baseUrl;

    /** 只写密钥，编辑留空保留原值 */
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    @ToString.Exclude
    @Size(max = 1000, groups = {AddGroup.class, EditGroup.class})
    private String apiKeyEnc;

    /** 显式清空现有密钥，优先于新值 */
    private Boolean clearApiKey;

    /** 上下文窗口大小，新增时默认 131072 */
    @Positive(groups = {AddGroup.class, EditGroup.class})
    private Integer contextWindow;

    /** 输入 Token 单价（元/百万 Token） */
    @DecimalMin(value = "0.0", groups = {AddGroup.class, EditGroup.class})
    private BigDecimal inputPricePerMillion;

    /** 输出 Token 单价（元/百万 Token） */
    @DecimalMin(value = "0.0", groups = {AddGroup.class, EditGroup.class})
    private BigDecimal outputPricePerMillion;

    /** 缓存读取 Token 单价（元/百万 Token） */
    @DecimalMin(value = "0.0", groups = {AddGroup.class, EditGroup.class})
    private BigDecimal cacheReadPricePerMillion;

    /** 计费币种（默认 CNY） */
    @Size(max = 16, groups = {AddGroup.class, EditGroup.class})
    private String currency;

    /** 显示顺序 */
    private Integer sortOrder;

    /** 是否默认模型 */
    @Pattern(regexp = "0|1", groups = {AddGroup.class, EditGroup.class})
    private String isDefault;

    /** 可见范围 */
    @Pattern(regexp = "ALL|DEPT|ROLE|PRIVATE", groups = {AddGroup.class, EditGroup.class})
    private String scopeType;

    /** 可选的同步授权列表（编辑/新增时与可见范围原子保存） */
    private List<@Valid MaResourceAuthBo> authGrants;

    /** 状态（0正常 1停用） */
    @Pattern(regexp = "0|1", groups = {AddGroup.class, EditGroup.class})
    private String status;

    /** 备注 */
    @Size(max = 500, groups = {AddGroup.class, EditGroup.class})
    private String remark;

    /** 独立地址必须有合法主机且不能携带凭据。 */
    @JsonIgnore
    @AssertTrue(message = "模型服务地址必须是无用户凭据的 HTTP(S) 地址", groups = {AddGroup.class, EditGroup.class})
    public boolean isBaseUrlValid() {
        if (baseUrl == null || baseUrl.isBlank()) {
            return true;
        }
        try {
            URI uri = URI.create(baseUrl.strip());
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                && uri.getHost() != null && uri.getRawUserInfo() == null && uri.getPort() <= 65535;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
