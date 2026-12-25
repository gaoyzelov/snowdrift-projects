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
 * <p>生成结果按配置类缓存，编译结果按 Schema 原文缓存。两级缓存分别应用以下限制。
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
     * 每级缓存的条目上限
     */
    private long cacheMaxSize = 256L;

    /**
     * 缓存条目在最后一次访问后多久失效，必须为正数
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
