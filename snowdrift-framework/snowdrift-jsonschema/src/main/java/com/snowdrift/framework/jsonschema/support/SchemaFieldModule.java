package com.snowdrift.framework.jsonschema.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.victools.jsonschema.generator.*;
import com.github.victools.jsonschema.generator.Module;
import com.snowdrift.framework.jsonschema.annotation.SchemaField;
import com.snowdrift.framework.jsonschema.enums.WidgetTypeEnum;
import com.snowdrift.framework.jsonschema.model.SelectOption;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;
import java.util.function.Function;

/**
 * {@link SchemaField} 到 JSON Schema 的映射模块。
 *
 * <p>只负责 UI 元数据，不碰校验约束：
 * <ul>
 *     <li>{@code label → title}、{@code description → description}、{@code defaultValue → default}；</li>
 *     <li>{@code placeholder → x-placeholder}、{@code order → x-order}、{@code widget → x-widget}；</li>
 *     <li>{@code selectProvider → oneOf: [{const, title}, ...]}，并强制 {@code x-widget = select}；</li>
 *     <li>属性按 {@code order} 升序排列，未标注该注解的字段排在最后。</li>
 * </ul>
 *
 * <p><b>{@code default} 按字段类型还原</b>：注解上只能写字面量字符串，如果原样输出，
 * 前端拿到的整型字段默认值会变成 {@code "4"}，数字控件无法识别；因此这里按键类型解析，
 * 解析失败只丢弃默认值并告警，不发出一份类型自相矛盾的 Schema。
 *
 * <p><b>容器元素不算字段</b>：数组/集合的 {@code items} 节点由 victools 造一个
 * {@code fake container item scope} 再走同一套解析器，那里 {@code getType()} 已是元素类型、
 * 注解也会被重新命中。因此取注解统一走 {@code ...IfSupported} 变体，它会返回 null，
 * 避免把字段的 {@code title} / {@code x-order} / {@code oneOf} 复制到每个元素上。
 *
 * <p>本模块注册在 {@code JacksonModule} 之前：同关键字的 resolver 以「先注册者优先」取值，
 * 而 {@code JacksonModule} 在字段级只与 {@code description} 有竞争（{@code @JsonPropertyDescription}），
 * 因此那个关键字以 {@code @SchemaField} 为准；{@code title} / {@code default} 没有来自 Jackson 的
 * 竞争 resolver，顺序对它们没有影响。{@code @SchemaField.description} 为空时仍会回退到 Jackson 的值。
 *
 * <p><b>属性排序不在这里安装</b>：{@code withPropertySorter} 是覆盖式 setter（最后调用者生效），
 * 必须由装配方在所有模块注册完成后统一安装，否则会被 {@code JacksonModule} 的
 * {@code RESPECT_JSONPROPERTY_ORDER} 静默顶掉。排序器见 {@link #PROPERTY_ORDER}。
 *
 * @author 83674
 * @since 1.0.0
 */
@Slf4j
public class SchemaFieldModule implements Module {

    /**
     * 未标注 {@link SchemaField} 的字段排在所有已标注字段之后
     */
    private static final int UNORDERED = Integer.MAX_VALUE;

    /**
     * 属性排序器：按 {@code order} 升序，相同时保持声明顺序（稳定排序）
     *
     * <p>由装配方在所有模块注册完成后通过 {@code forTypesInGeneral().withPropertySorter(...)}
     * 安装：该方法在 victools 里是「最后调用者生效」的 setter，放在模块内部会被后续模块覆盖。
     */
    public static final Comparator<MemberScope<?, ?>> PROPERTY_ORDER =
            Comparator.comparingInt(SchemaFieldModule::orderOf);

    /**
     * 动态枚举解析器：按提供者类型取选项列表
     */
    private final Function<Class<? extends SelectOptionProvider>, List<SelectOption>> optionResolver;

    /**
     * @param optionResolver 动态枚举解析器，由调用方负责从容器中取 Bean
     */
    public SchemaFieldModule(Function<Class<? extends SelectOptionProvider>, List<SelectOption>> optionResolver) {
        this.optionResolver = Objects.requireNonNull(optionResolver, "动态枚举解析器不能为 null");
    }

    @Override
    public void applyToConfigBuilder(SchemaGeneratorConfigBuilder builder) {
        builder.forFields()
                .withTitleResolver(this::resolveTitle)
                .withDescriptionResolver(this::resolveDescription)
                .withDefaultResolver(this::resolveDefault)
                .withInstanceAttributeOverride(this::applyUiAttributes);
    }

    /**
     * {@code label → title}
     *
     * @param field 字段
     * @return 标题；未标注时为 null
     */
    private String resolveTitle(FieldScope field) {
        SchemaField annotation = annotationOf(field);
        return annotation == null ? null : annotation.label();
    }

    /**
     * {@code description → description}
     *
     * @param field 字段
     * @return 描述；未标注或为空时为 null
     */
    private String resolveDescription(FieldScope field) {
        SchemaField annotation = annotationOf(field);
        return annotation == null ? null : StringUtils.defaultIfBlank(annotation.description(), null);
    }

    /**
     * {@code defaultValue → default}，按字段类型还原字面量
     *
     * @param field 字段
     * @return 默认值；未配置或无法按字段类型解析时为 null
     */
    private Object resolveDefault(FieldScope field) {
        SchemaField annotation = annotationOf(field);
        if (annotation == null || StringUtils.isBlank(annotation.defaultValue())) {
            return null;
        }
        return convertDefault(field, annotation.defaultValue().trim());
    }

    /**
     * 写入 {@code x-*} 关键字与动态枚举选项
     *
     * @param node    当前字段的 Schema 节点
     * @param field   字段
     * @param context 生成上下文
     */
    private void applyUiAttributes(ObjectNode node, FieldScope field, SchemaGenerationContext context) {
        SchemaField annotation = annotationOf(field);
        if (annotation == null) {
            return;
        }
        node.put("x-order", annotation.order());
        if (StringUtils.isNotBlank(annotation.placeholder())) {
            node.put("x-placeholder", annotation.placeholder());
        }

        WidgetTypeEnum widget = annotation.widget();
        List<SelectOption> options = resolveOptions(field, annotation, context.getGeneratorConfig().getObjectMapper());
        if (!options.isEmpty()) {
            widget = WidgetTypeEnum.SELECT;
            writeOptions(node.putArray("oneOf"), options,
                    context.getGeneratorConfig().getObjectMapper());
        }
        node.put("x-widget", (widget == null ? WidgetTypeEnum.TEXT : widget).getCode());
    }

    /**
     * 写入 {@code oneOf: [{const, title}, ...]}
     *
     * @param oneOf   目标数组
     * @param options 已去重的选项
     * @param mapper  生成上下文自带的 Jackson 序列化器
     */
    private void writeOptions(ArrayNode oneOf, List<SelectOption> options, ObjectMapper mapper) {
        for (SelectOption option : options) {
            ObjectNode item = oneOf.addObject();
            item.set("const", mapper.valueToTree(option.getValue()));
            if (StringUtils.isNotBlank(option.getLabel())) {
                item.put("title", option.getLabel());
            }
        }
    }

    /**
     * 解析动态枚举选项并去重
     *
     * <p>{@code oneOf} 要求「恰好匹配一项」，同一取值出现两次会让它永远不成立，
     * 因此这里按取值去重；取值为 null 的选项无法作为 {@code const}，直接跳过。
     *
     * @param field      字段
     * @param annotation 字段注解
     * @return 去重后的选项；未指定提供者或提供者无数据时返回空列表
     */
    private List<SelectOption> resolveOptions(FieldScope field, SchemaField annotation, ObjectMapper mapper) {
        Class<? extends SelectOptionProvider> providerClass = annotation.selectProvider();
        if (providerClass == null || SelectOptionProvider.None.class.equals(providerClass)) {
            return List.of();
        }
        Class<?> fieldType = field.getType().getErasedType();
        if (Collection.class.isAssignableFrom(fieldType) || fieldType.isArray()) {
            // 选项约束的是单个取值，直接挂在数组节点上会变成「整个数组必须等于其中某个值」
            log.warn("集合字段不支持动态枚举，已忽略 selectProvider: field={}, type={}",
                    field.getName(), fieldType.getSimpleName());
            return List.of();
        }
        List<SelectOption> options = optionResolver.apply(providerClass);
        if (options == null || options.isEmpty()) {
            // 选项为空时不能写 oneOf：空数组会让所有取值都不合法，字段退化为按声明的控件渲染
            log.warn("动态枚举提供者未返回任何选项，字段按普通输入处理: field={}, provider={}",
                    field.getName(), providerClass.getName());
            return List.of();
        }
        Map<Object, SelectOption> unique = new LinkedHashMap<>();
        for (SelectOption option : options) {
            if (option == null || option.getValue() == null) {
                log.warn("忽略取值缺失的枚举选项: field={}, provider={}", field.getName(), providerClass.getName());
                continue;
            }
            JsonNode value = mapper.valueToTree(option.getValue());
            // JSON 数字按数值比较，字符串 "1" 和数字 1 则是不同选项。
            Object key = value.isNumber() ? value.decimalValue().stripTrailingZeros() : value;
            SelectOption existing = unique.putIfAbsent(key, option);
            if (existing != null) {
                log.warn("枚举选项取值重复，已忽略后者: field={}", field.getName());
            }
        }
        return List.copyOf(unique.values());
    }

    /**
     * 按字段类型还原默认值字面量
     *
     * @param field 字段
     * @param text  注解上的字面量
     * @return 与字段类型匹配的默认值；解析失败返回 null
     */
    private Object convertDefault(FieldScope field, String text) {
        Class<?> type = field.getType().getErasedType();
        try {
            if (type == int.class || type == Integer.class) {
                return Integer.valueOf(text);
            }
            if (type == long.class || type == Long.class) {
                return Long.valueOf(text);
            }
            if (type == short.class || type == Short.class) {
                return Short.valueOf(text);
            }
            if (type == byte.class || type == Byte.class) {
                return Byte.valueOf(text);
            }
            if (type == double.class || type == Double.class) {
                return Double.valueOf(text);
            }
            if (type == float.class || type == Float.class) {
                return Float.valueOf(text);
            }
            if (type == BigDecimal.class) {
                return new BigDecimal(text);
            }
            if (type == BigInteger.class) {
                return new BigInteger(text);
            }
            if (type == boolean.class || type == Boolean.class) {
                return parseBoolean(text);
            }
            return text;
        } catch (IllegalArgumentException e) {
            log.warn("默认值与字段类型不匹配，已忽略: field={}, type={}",
                    field.getName(), type.getSimpleName());
            return null;
        }
    }

    /**
     * 严格解析布尔字面量
     *
     * <p>{@code Boolean.valueOf} 对任意非 "true" 的输入都返回 false，会把配置错误静默成 false，
     * 因此这里只接受 "true" / "false"。
     *
     * @param text 字面量
     * @return 布尔值
     * @throws IllegalArgumentException 字面量不是 true/false
     */
    private Boolean parseBoolean(String text) {
        if ("true".equalsIgnoreCase(text)) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(text)) {
            return Boolean.FALSE;
        }
        throw new IllegalArgumentException("布尔默认值只能是 true / false: " + text);
    }

    /**
     * 字段上的 {@link SchemaField}
     *
     * <p>用 {@code ...IfSupported} 变体：容器元素等“假作用域”直接返回 null，
     * 否则字段的 UI 元数据会被复制到数组的 {@code items} 上。
     *
     * @param member 字段/方法作用域
     * @return 注解；未标注或为容器元素作用域时为 null
     */
    private SchemaField annotationOf(MemberScope<?, ?> member) {
        return member.getAnnotationConsideringFieldAndGetterIfSupported(SchemaField.class);
    }

    /**
     * 取排序号
     *
     * @param member 字段/方法作用域
     * @return 排序号；未标注时为 {@link #UNORDERED}
     */
    private static int orderOf(MemberScope<?, ?> member) {
        SchemaField annotation = member.getAnnotationConsideringFieldAndGetterIfSupported(SchemaField.class);
        return annotation == null ? UNORDERED : annotation.order();
    }
}
