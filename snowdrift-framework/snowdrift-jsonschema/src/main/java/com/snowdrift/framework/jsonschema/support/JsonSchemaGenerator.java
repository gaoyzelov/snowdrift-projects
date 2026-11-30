package com.snowdrift.framework.jsonschema.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.victools.jsonschema.generator.*;
import com.github.victools.jsonschema.module.jackson.JacksonModule;
import com.github.victools.jsonschema.module.jakarta.validation.JakartaValidationModule;
import com.github.victools.jsonschema.module.jakarta.validation.JakartaValidationOption;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.snowdrift.framework.base.util.AssertUtil;
import com.snowdrift.framework.jsonschema.model.SelectOption;
import com.snowdrift.framework.jsonschema.properties.JsonSchemaProperties;
import lombok.extern.slf4j.Slf4j;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.function.Function;

/**
 * 节点配置 JSON Schema 生成器（victools 驱动）。
 *
 * <p>把配置 POJO 转成 <b>Draft 2020-12</b> 的 JSON Schema，供前端渲染动态表单、供
 * {@link JsonSchemaValidator} 校验用户提交的配置：
 * <ul>
 *     <li>Jakarta 注解（{@code @NotNull} / {@code @Size} / {@code @Pattern} / {@code @Min} ...）→ 校验约束，
 *         {@code @NotNull} 同时进 {@code required}；</li>
 *     <li>{@link com.snowdrift.framework.jsonschema.annotation.SchemaField} → UI 元数据，见 {@link SchemaFieldModule}；</li>
 *     <li>Jackson 注解（{@code @JsonProperty} 等）→ 字段名与忽略规则。</li>
 * </ul>
 *
 * <p><b>线程安全</b>：{@link SchemaGenerator} 与 Guava {@code Cache} 都是线程安全的，
 * 生成结果对同一个类恒定，因此缓存命中率高、并发下无双检问题。
 *
 * <p><b>为什么是 Bean 而不是静态方法</b>：动态枚举要按类型从容器取 {@link SelectOptionProvider}
 * Bean，静态方法拿不到容器；缓存上限也需要跟着配置走。
 *
 * @author 83674
 * @since 1.0.0
 */
@Slf4j
public class JsonSchemaGenerator {

    /**
     * 生成的 Schema 原文，key 为配置类型
     */
    private final Cache<Class<?>, String> schemaCache;

    /**
     * victools 生成器
     */
    private final SchemaGenerator schemaGenerator;

    /**
     * @param properties     配置项
     * @param optionResolver 动态枚举解析器
     */
    public JsonSchemaGenerator(JsonSchemaProperties properties,
                               Function<Class<? extends SelectOptionProvider>, List<SelectOption>> optionResolver) {
        AssertUtil.notNull(properties, "Schema 配置项不能为空");

        // 模块顺序即优先级：同名关键字的 resolver 是「先注册者优先」（getFirstDefinedValue），
        // 因此 SchemaFieldModule 必须在 JacksonModule 之前，否则 @JsonPropertyDescription 会抢走 description
        SchemaGeneratorConfigBuilder builder = new SchemaGeneratorConfigBuilder(
                SchemaVersion.DRAFT_2020_12, OptionPreset.PLAIN_JSON)
                // @SchemaField → title / description / default / x-* / oneOf
                .with(new SchemaFieldModule(optionResolver))
                // Jackson 注解：@JsonProperty 改名、@JsonIgnore 忽略
                .with(new JacksonModule())
                // Jakarta 校验：@NotNull → required，@Size/@Pattern/@Min 等 → 对应约束；
                // pattern 必须显式开启 INCLUDE_PATTERN_EXPRESSIONS，否则 @Pattern 一个关键字都不输出
                .with(new JakartaValidationModule(
                        JakartaValidationOption.NOT_NULLABLE_FIELD_IS_REQUIRED,
                        JakartaValidationOption.INCLUDE_PATTERN_EXPRESSIONS))
                // 输出 $schema，便于前端与校验器直接识别方言
                .with(Option.SCHEMA_VERSION_INDICATOR);

        // withPropertySorter 是覆盖式 setter（最后调用者生效），必须在所有模块注册之后安装：
        // 否则 JacksonModule 开启 RESPECT_JSONPROPERTY_ORDER 时会静默顶掉按 @SchemaField.order 的排序
        builder.forTypesInGeneral().withPropertySorter(SchemaFieldModule.PROPERTY_ORDER);

        SchemaGeneratorConfig config = builder.build();
        this.schemaGenerator = new SchemaGenerator(config);
        this.schemaCache = CacheBuilder.newBuilder()
                .maximumSize(properties.getCacheMaxSize())
                .expireAfterAccess(properties.getCacheExpireAfterAccess())
                .build();
    }

    /**
     * 生成指定配置类型的 JSON Schema
     *
     * @param configType 配置类型
     * @return Draft 2020-12 的 JSON Schema 字符串
     */
    public String generate(Class<?> configType) {
        AssertUtil.notNull(configType, "配置类型不能为空");

        String cached = schemaCache.getIfPresent(configType);
        if (cached != null) {
            return cached;
        }
        ObjectNode schemaNode = schemaGenerator.generateSchema(configType);
        warnIfNoProperties(configType, schemaNode);
        String schema = schemaNode.toString();
        schemaCache.put(configType, schema);
        log.debug("已生成配置 Schema: type={}, length={}", configType.getName(), schema.length());
        return schema;
    }

    /**
     * 生成结果没有任何属性时告警
     *
     * <p>victools 走 Jackson 内省决定「哪些字段算属性」：字段既无 getter/setter 也无
     * {@code @JsonProperty} 时会被静默跳过。整类字段全被跳过时，Schema 只剩
     * {@code {"type":"object"}}，{@code required} 一并消失，校验会变成全部放行且不报错。
     *
     * <p>这里只告警、不改行为：空配置本身是合法输入（例如一个只有继承字段的配置类），
     * 真正要防的是「看起来正常、实际不设防」，所以至少把它暴露到日志里。
     *
     * @param configType 配置类型
     * @param schemaNode 生成的 Schema
     */
    private void warnIfNoProperties(Class<?> configType, ObjectNode schemaNode) {
        JsonNode properties = schemaNode.get("properties");
        if (properties != null && !properties.isEmpty()) {
            return;
        }
        long fieldCount = countConfigFields(configType);
        if (fieldCount == 0) {
            // 真的没有字段，属于合法的空配置，不必打扰
            return;
        }
        log.warn("配置类未生成任何属性，校验将全部放行: type={}, fields={}；"
                        + "请确认字段有 getter/setter 或 @JsonProperty（推荐 Lombok @Data），或已全部被 @JsonIgnore 排除",
                configType.getName(), fieldCount);
    }

    /**
     * 统计参与映射的字段数
     *
     * @param configType 配置类型
     * @return 字段数（含父类，排除 static 与编译器合成字段）
     */
    private static long countConfigFields(Class<?> configType) {
        long count = 0;
        for (Class<?> current = configType; current != null && current != Object.class;
             current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (!field.isSynthetic() && !Modifier.isStatic(field.getModifiers())) {
                    count++;
                }
            }
        }
        return count;
    }
}
