package com.snowdrift.framework.jsonschema.support;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONException;
import com.alibaba.fastjson2.JSONObject;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.networknt.schema.*;
import com.networknt.schema.Error;
import com.networknt.schema.path.NodePath;
import com.snowdrift.framework.base.exception.BizException;
import com.snowdrift.framework.base.result.ResultCode;
import com.snowdrift.framework.base.util.AssertUtil;
import com.snowdrift.framework.jsonschema.properties.JsonSchemaProperties;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 节点配置 JSON Schema 校验器。
 *
 * <p>把用户提交的配置 JSON 交给 {@link JsonSchemaGenerator} 生成的 Schema 校验，校验不通过时抛
 * {@link BizException}，{@code code} 为 {@link ResultCode#BAD_REQUEST}，{@code msg} 汇总全部错误项。
 *
 * <p>两条边界：
 * <ul>
 *     <li><b>内容必须是 JSON 对象</b>：先用 fastjson2 解析一次，把「不是合法 JSON」与
 *         「是合法 JSON 但违反约束」分开报，前者不会进入 Schema 校验；</li>
 *     <li><b>编译后的 Schema 会缓存</b>：{@code Schema} 是线程安全的，编译一次可重复使用，
 *         避免每次校验都重新解析 Schema 原文。</li>
 * </ul>
 *
 * <p>错误信息里的路径取自网络校验库给出的实例位置（如 {@code engine}），关键字被翻译为中文，
 * 未收录的关键字回落原始英文消息——宁可中英混杂，也不要吞掉具体原因。
 *
 * @author 83674
 * @since 1.0.0
 */
@Slf4j
public class JsonSchemaValidator {

    /**
     * 关键字到中文提示的映射
     */
    private static final Map<String, String> KEYWORD_MESSAGES = Map.ofEntries(
            Map.entry("required", "缺少必填字段"),
            Map.entry("type", "数据类型不正确"),
            Map.entry("minLength", "长度小于允许的最小值"),
            Map.entry("maxLength", "长度超过允许的最大值"),
            Map.entry("minimum", "数值小于允许的最小值"),
            Map.entry("maximum", "数值超过允许的最大值"),
            Map.entry("exclusiveMinimum", "数值必须大于允许的最小值"),
            Map.entry("exclusiveMaximum", "数值必须小于允许的最大值"),
            Map.entry("pattern", "格式不符合要求"),
            Map.entry("format", "格式不正确"),
            Map.entry("enum", "取值不在允许的范围内"),
            Map.entry("const", "取值不在允许的范围内"),
            Map.entry("oneOf", "取值不在允许的范围内"),
            Map.entry("minItems", "数量少于允许的最小值"),
            Map.entry("maxItems", "数量超过允许的最大值"),
            Map.entry("uniqueItems", "存在重复项"),
            Map.entry("additionalProperties", "存在不允许的字段"));

    /**
     * 编译后的 Schema，key 为 Schema 原文
     *
     * <p>用原文而不是配置类做 key：动态枚举会让同一个类产出不同 Schema，
     * 两侧都以 {@code Class} 为 key 时，生成器与校验器的失效时间各自独立计算，
     * 会出现「前端拿到的选项被后端判为非法」的分叉窗口。
     */
    private final Cache<String, Schema> schemaCache;

    /**
     * Schema 生成器
     */
    private final JsonSchemaGenerator schemaGenerator;

    /**
     * 校验器注册表，方言固定为 Draft 2020-12
     */
    private final SchemaRegistry schemaRegistry =
            SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);

    /**
     * @param properties      配置项
     * @param schemaGenerator Schema 生成器
     */
    public JsonSchemaValidator(JsonSchemaProperties properties, JsonSchemaGenerator schemaGenerator) {
        AssertUtil.notNull(properties, "Schema 配置项不能为空");
        this.schemaGenerator = Objects.requireNonNull(schemaGenerator, "Schema 生成器不能为空");
        this.schemaCache = CacheBuilder.newBuilder()
                .maximumSize(properties.getCacheMaxSize())
                .expireAfterAccess(properties.getCacheExpireAfterAccess())
                .build();
    }

    /**
     * 校验配置内容
     *
     * @param configJson 用户提交的配置 JSON
     * @param configType 配置类型
     * @throws BizException 内容不是 JSON 对象，或违反 Schema 约束
     */
    public void validate(String configJson, Class<?> configType) {
        AssertUtil.notBlank(configJson, "配置内容不能为空");
        AssertUtil.notNull(configType, "配置类型不能为空");

        assertJsonObject(configJson);
        try {
            List<Error> errors = schemaOf(configType).validate(configJson, InputFormat.JSON);
            if (errors.isEmpty()) {
                return;
            }
            String message = errors.stream()
                    .map(this::format)
                    .distinct()
                    .reduce((left, right) -> left + "；" + right)
                    .orElse("配置内容不符合要求");
            log.warn("配置校验未通过: type={}, message={}", configType.getSimpleName(), message);
            throw new BizException(ResultCode.BAD_REQUEST.code(), message);
        } catch (BizException e) {
            throw e;
        } catch (RuntimeException e) {
            // Schema 生成或校验器内部异常属于服务端问题，不能当成「用户填错」返回
            log.error("配置校验异常: type={}", configType.getName(), e);
            throw new BizException(ResultCode.INTERNAL_SERVER_ERROR.code(),
                    "配置校验失败，请稍后重试", e);
        }
    }

    /**
     * 断言内容是 JSON 对象
     *
     * <p>不把底层解析异常的消息透给用户：fastjson2 的提示带着 offset、版本号等实现细节，
     * 对填配置的人没有意义；原始异常保留为 {@code cause}，排查时照样能拿到。
     *
     * @param configJson 配置内容
     * @throws BizException 无法解析或不是 JSON 对象
     */
    private void assertJsonObject(String configJson) {
        try {
            JSONObject object = JSON.parseObject(configJson);
            if (object == null) {
                throw new BizException(ResultCode.BAD_REQUEST.code(), "配置内容必须是 JSON 对象");
            }
        } catch (JSONException e) {
            log.warn("配置内容不是合法 JSON 对象: length={}", configJson.length(), e);
            throw new BizException(ResultCode.BAD_REQUEST.code(),
                    "配置内容不是合法的 JSON 对象，请检查格式", e);
        }
    }

    /**
     * 取编译后的 Schema，未命中时生成并编译
     *
     * <p>先向生成器要当前 Schema 文本（生成器自己缓存了文本，取用成本是一次 map 查找），
     * 再按文本命中编译缓存：生成器返回什么，校验器就按什么校验，两侧永不分叉。
     *
     * @param configType 配置类型
     * @return 编译后的 Schema
     */
    private Schema schemaOf(Class<?> configType) {
        String schemaJson = schemaGenerator.generate(configType);
        Schema cached = schemaCache.getIfPresent(schemaJson);
        if (cached != null) {
            return cached;
        }
        Schema schema = schemaRegistry.getSchema(schemaJson, InputFormat.JSON);
        schemaCache.put(schemaJson, schema);
        return schema;
    }

    /**
     * 把单条校验错误格式化为「[路径] 中文原因」
     *
     * <p>网络校验库对两类错误的路径给法不对称：{@code required} 的 {@code getProperty()} 是
     * <b>缺失的字段名</b>（父对象路径在 {@code instanceLocation} 里），其他关键字正好相反。
     * 因此 {@code required} 要把父路径和字段名拼起来，否则只剩一个 {@code [name]}：
     * 既看不出是哪个对象缺字段，两条同名字段的错误还会被 {@code distinct()} 合并成一条。
     *
     * @param error 校验错误
     * @return 面向用户的提示
     */
    private String format(Error error) {
        String location = readablePath(locationOf(error));
        String path;
        if ("required".equals(error.getKeyword())) {
            String name = error.getProperty();
            path = StringUtils.isBlank(name) ? location
                    : (StringUtils.isBlank(location) ? name : location + "." + name);
        } else {
            path = StringUtils.isBlank(location) ? error.getProperty() : location;
        }
        String text = KEYWORD_MESSAGES.getOrDefault(error.getKeyword(), error.getMessage());
        return StringUtils.isBlank(path) ? text : "[" + path + "] " + text;
    }

    /**
     * 取错误的实例位置
     *
     * @param error 校验错误
     * @return 位置字符串，如 {@code /items/0/name}；无位置时为 null
     */
    private static String locationOf(Error error) {
        NodePath location = error.getInstanceLocation();
        return location == null ? null : location.toString();
    }

    /**
     * 把库给出的位置转成可读字段路径
     *
     * <p>{@code /items/0/name} → {@code items[0].name}：数字段是数组下标，
     * 直接写成斜杠路径时用户无法区分「嵌套对象字段」与「数组元素」。
     *
     * @param rawPath 原始路径，如 {@code $.a} / {@code /a/0/b}
     * @return 可读路径；指向根节点时为 null
     */
    private static String readablePath(String rawPath) {
        if (StringUtils.isBlank(rawPath) || "$".equals(rawPath)) {
            return null;
        }
        String[] segments = StringUtils.split(StringUtils.removeStart(rawPath, "$."), '/');
        if (segments == null) {
            return null;
        }
        StringBuilder builder = new StringBuilder();
        for (String segment : segments) {
            if (segment.isEmpty()) {
                continue;
            }
            if (StringUtils.isNumeric(segment)) {
                builder.append('[').append(segment).append(']');
            } else {
                if (builder.length() > 0) {
                    builder.append('.');
                }
                builder.append(segment);
            }
        }
        return builder.length() == 0 ? null : builder.toString();
    }
}
