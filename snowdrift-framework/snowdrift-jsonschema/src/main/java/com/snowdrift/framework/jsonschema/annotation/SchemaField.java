package com.snowdrift.framework.jsonschema.annotation;

import com.snowdrift.framework.jsonschema.enums.WidgetTypeEnum;
import com.snowdrift.framework.jsonschema.support.SelectOptionProvider;

import java.lang.annotation.*;

/**
 * 节点配置字段的 Schema 元数据注解（UI 层面）。
 *
 * <p>标注在配置类字段上，驱动前端动态表单渲染。与 Jakarta Validation 注解（{@code @NotNull}、
 * {@code @Size} 等）职责分离，两者共同生成同一份 JSON Schema：
 *
 * <table border="1">
 *     <caption>职责划分</caption>
 *     <tr><th>来源</th><th>产出</th></tr>
 *     <tr><td>Jakarta Validation</td><td>校验约束：{@code required} / {@code minLength} / {@code minimum} / {@code pattern}</td></tr>
 *     <tr><td>{@code @SchemaField}</td><td>UI 元数据：{@code title} / {@code description} / {@code default} / {@code x-widget} / {@code x-order} / {@code oneOf}</td></tr>
 * </table>
 *
 * <p>字段上有本注解时，属性按 {@link #order()} 升序排列；没有本注解的字段排在最后。
 *
 * <pre>{@code
 * @NotBlank
 * @SchemaField(label = "ASR 引擎", order = 1, placeholder = "请选择引擎",
 *              selectProvider = AsrEngineOptionProvider.class)
 * private String engine;
 *
 * @NotNull
 * @SchemaField(label = "并发数", order = 2, widget = WidgetTypeEnum.NUMBER, defaultValue = "4")
 * private Integer concurrency;
 * }</pre>
 *
 * @author 83674
 * @date 2026/7/24
 * @since 1.0.0
 */
@Documented
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface SchemaField {

    /**
     * 字段标签（必填）→ {@code title}
     *
     * @return 前端展示的字段名
     */
    String label();

    /**
     * 输入提示 → {@code x-placeholder}
     *
     * @return 占位提示，为空时不输出该关键字
     */
    String placeholder() default "";

    /**
     * 默认值（前端表单预设值，非校验约束）→ {@code default}
     *
     * <p>字面量会按字段类型还原：整型字段写 {@code "4"} 输出数字 {@code 4}，布尔字段只接受
     * {@code true} / {@code false}；无法按字段类型解析时丢弃默认值并告警，不输出类型矛盾的 Schema。
     *
     * @return 默认值字面量，为空时不输出
     */
    String defaultValue() default "";

    /**
     * 字段描述 → {@code description}（标准关键字，不再重复写 {@code x-description}）
     *
     * @return 字段描述，为空时不输出
     */
    String description() default "";

    /**
     * 前端控件类型 → {@code x-widget}
     *
     * <p>指定了 {@link #selectProvider()} 时会被强制覆盖为 {@link WidgetTypeEnum#SELECT}，
     * 因此该属性仅在无 selectProvider 时生效。
     *
     * @return 控件类型
     */
    WidgetTypeEnum widget() default WidgetTypeEnum.TEXT;

    /**
     * 排序号（越小越靠前）→ {@code x-order}
     *
     * @return 排序号
     */
    int order() default 0;

    /**
     * 动态枚举提供者（Spring Bean Class）
     *
     * <p>指定后：自动生成 {@code oneOf: [{const, title}, ...]}，并强制 {@code x-widget = "select"}。
     * 提供者必须注册为 Spring Bean，否则生成 Schema 时抛 {@code BizException} 指出缺失的类型。
     * 不指定时使用 {@link SelectOptionProvider.None}。
     *
     * @return 提供者类型
     */
    Class<? extends SelectOptionProvider> selectProvider() default SelectOptionProvider.None.class;
}
