package com.snowdrift.framework.jsonschema.model;

import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.io.Serial;
import java.io.Serializable;

/**
 * 动态枚举选项。
 *
 * <p>生成 Schema 时映射为 {@code oneOf} 的一项：{@code value → const}、{@code label → title}。
 *
 * <p>{@code value} 用 {@code Object}：同一份选项既可能落在字符串字段（如 {@code "whisper"}），
 * 也可能落在整型字段（如 {@code 1}），由使用方按字段类型决定。
 *
 * @author 83674
 * @date 2026/7/24
 * @since 1.0.0
 */
@Getter
@Builder
@EqualsAndHashCode
public class SelectOption implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 前端展示值 → {@code title}
     */
    private final String label;

    /**
     * 实际存储值 → {@code const}
     */
    private final Object value;

    /**
     * 构造选项
     *
     * @param label 前端展示值
     * @param value 实际存储值
     * @return 选项
     */
    public static SelectOption of(String label, Object value) {
        return SelectOption.builder()
                .label(label)
                .value(value)
                .build();
    }
}
