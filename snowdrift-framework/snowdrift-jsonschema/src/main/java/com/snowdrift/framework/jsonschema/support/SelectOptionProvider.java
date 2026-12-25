package com.snowdrift.framework.jsonschema.support;


import com.snowdrift.framework.jsonschema.annotation.SchemaField;
import com.snowdrift.framework.jsonschema.model.SelectOption;

import java.util.List;

/**
 * 动态枚举提供者。
 *
 * <p>实现类需注册为 <b>Spring Bean</b>，再通过 {@link SchemaField#selectProvider()} 引用其 Class。
 * 选项在<b>每次生成 Schema 时</b>实时获取，因此新增/下线的枚举值不需要重启即可生效
 * （Schema 缓存失效后即可见，见 {@code snowdrift.jsonschema.cache-expire-after-access}）。
 *
 * <p>不直接返回 {@code oneOf} 结构：选项的 JSON 形状属于 Schema 生成侧，
 * 提供者只描述「有哪些值、各自怎么展示」，避免每个实现各写一份 JSON。
 *
 * @author 83674
 * @date 2026/7/24
 * @since 1.0.0
 */
public interface SelectOptionProvider {

    /**
     * 获取枚举选项列表
     *
     * @return 选项列表；返回空列表时该字段退化为普通输入控件，不输出 {@code oneOf}
     */
    List<SelectOption> getOptions();

    /**
     * 未指定 Provider 的默认占位实现
     *
     * <p>只用于注解默认值，生成 Schema 时会被识别并跳过，不会从容器中解析，
     * 因此无需注册为 Bean。
     */
    final class None implements SelectOptionProvider {

        @Override
        public List<SelectOption> getOptions() {
            return List.of();
        }
    }
}
