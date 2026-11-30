package com.snowdrift.framework.jsonschema.properties;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * 动态配置 Schema 配置项。
 *
 * <pre>
 * ibp:
 *   jsonschema:
 *     enabled: true
 *     cache-max-size: 256
 *     cache-expire-after-access: 1h
 * </pre>
 *
 * <p>Schema 生成与编译都只依赖 Java 类型，结果对同一个类恒定，因此两级缓存（生成的字符串、
 * 编译后的 Schema）只用于限制内存占用，不影响语义。
 *
 * @author 83674
 * @since 1.0.0
 */
@Data
@Validated
@ConfigurationProperties(prefix = "snowdrift.jsonschema")
public class JsonSchemaProperties {

    /**
     * 是否启用动态配置 Schema 能力
     */
    private boolean enabled = true;

    /**
     * 缓存的 Schema 条目上限（按配置类计），超过后按最近最少使用淘汰
     */
    private long cacheMaxSize = 256L;

    /**
     * 缓存条目在最后一次访问后多久失效，必须为正数
     *
     * <p>失效只会导致下次重新生成，不会影响正确性，因此可以放心设置。
     */
    @NotNull(message = "Schema 缓存过期时间不能为 null，请检查配置项 snowdrift.jsonschema.cache-expire-after-access")
    private Duration cacheExpireAfterAccess = Duration.ofHours(1);

    /**
     * 缓存条目上限必须大于 0
     *
     * @return true 表示合法
     */
    @AssertTrue(message = "Schema 缓存条目上限必须大于 0，请检查配置项 snowdrift.jsonschema.cache-max-size")
    public boolean isCacheMaxSizePositive() {
        return cacheMaxSize > 0;
    }

    /**
     * 缓存过期时间必须为正数
     *
     * @return true 表示合法
     */
    @AssertTrue(message = "Schema 缓存过期时间必须大于 0，请检查配置项 snowdrift.jsonschema.cache-expire-after-access")
    public boolean isCacheExpireAfterAccessPositive() {
        return cacheExpireAfterAccess != null
                && !cacheExpireAfterAccess.isZero()
                && !cacheExpireAfterAccess.isNegative();
    }
}
