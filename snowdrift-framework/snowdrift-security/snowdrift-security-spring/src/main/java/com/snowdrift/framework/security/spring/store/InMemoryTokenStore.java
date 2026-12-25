package com.snowdrift.framework.security.spring.store;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.snowdrift.framework.security.util.SecurityUtil;
import com.snowdrift.framework.context.security.SecurityContext;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;

/**
 * 基于内存的 {@link TokenStore} 实现
 * <p>
 * 使用 Guava Cache 存储 Token 映射，LRU 自动淘汰防止内存溢出。
 * 绝对过期和闲置过期由 {@link AbstractTokenStore#get(String)} 统一校验。
 * 仅适用于开发或单实例部署；使用者必须显式选择 MEMORY 模式，Redis 不可用时不会自动回退。
 * </p>
 *
 * @author gaoyzelov
 * @date 2026/5/27
 * @since 1.0.0
 */
@Slf4j
public class InMemoryTokenStore extends AbstractTokenStore {

    private final Cache<String, TokenEntry> cache;

    public InMemoryTokenStore(long timeout, long idle) {
        super(Duration.ofSeconds(timeout), Duration.ofSeconds(idle));
        // timeout <= 0 表示永不过期；Guava 不允许设置非正的 expireAfterAccess，此时不启用该过期策略
        CacheBuilder<Object, Object> cacheBuilder = CacheBuilder.newBuilder().maximumSize(2048);
        if (timeout > 0) {
            cacheBuilder.expireAfterAccess(Duration.ofSeconds(timeout));
        }
        this.cache = cacheBuilder.build();
    }

    @Override
    protected void doPut(String token, TokenEntry entry, Duration ttl) {
        log.debug("内存 TokenStore 写入: token={}, ttl={}s", SecurityUtil.desensitizeToken(token),
                ttl == null || ttl.toMillis() <= 0 ? -1 : ttl.getSeconds());
        SecurityContext context = entry.getContext();
        cache.put(token, new TokenEntry(context == null ? null : context.copy(), entry.getExpireAt(), entry.getLastActiveAt()));
    }

    @Override
    protected TokenEntry doGet(String token) {
        return cache.getIfPresent(token);
    }

    @Override
    protected void touch(String token, TokenEntry entry) {
        cache.asMap().computeIfPresent(token, (k, v) ->
            new TokenEntry(v.getContext(), v.getExpireAt(), System.currentTimeMillis()));
    }

    @Override
    public void remove(String token) {
        cache.invalidate(token);
        log.debug("内存 TokenStore 移除: token={}", SecurityUtil.desensitizeToken(token));
    }
}
