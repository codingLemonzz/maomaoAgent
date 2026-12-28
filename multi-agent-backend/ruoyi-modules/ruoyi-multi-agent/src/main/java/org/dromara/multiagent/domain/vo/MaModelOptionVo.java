package org.dromara.multiagent.domain.vo;

import org.dromara.multiagent.domain.MaModel;

import java.io.Serializable;

/** 工作台和 Agent 表单共用的模型选项，不包含连接地址或凭据。 */
public record MaModelOptionVo(Long id, String modelCode, String modelName, String provider,
                              Integer contextWindow, String isDefault) implements Serializable {
    public MaModelOptionVo(MaModel model) {
        this(model.getId(), model.getModelCode(), model.getModelName(), model.getProvider(),
            model.getContextWindow(), model.getIsDefault());
    }
}
