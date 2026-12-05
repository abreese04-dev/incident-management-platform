package com.ims.common.config;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator;

@Configuration(proxyBeanMethods = false)
@EnableCaching
public class CacheConfig implements CachingConfigurer {

	/** Redis problems must never fail a request: every cache error falls through to the method (and the database). */
	private final ResilientCacheErrorHandler errorHandler = new ResilientCacheErrorHandler(Clock.systemUTC());

	@Override
	public CacheErrorHandler errorHandler() {
		return errorHandler;
	}

	/**
	 * Redis-backed cache manager. It backs off when {@code spring.cache.type} is anything but {@code redis} (unset
	 * counts as redis), so benchmarks can run with {@code spring.cache.type=none}: {@code @EnableCaching} stays, and
	 * Spring Boot's own cache auto-configuration then provides a no-op manager.
	 */
	@Bean
	@ConditionalOnProperty(name = "spring.cache.type", havingValue = "redis", matchIfMissing = true)
	public CacheManager cacheManager(RedisConnectionFactory connectionFactory, ImsProperties props) {
		// Typing is restricted to our own DTOs and JDK collections: no arbitrary-class deserialization from Redis.
		GenericJacksonJsonRedisSerializer json = GenericJacksonJsonRedisSerializer.builder()
				.enableDefaultTyping(BasicPolymorphicTypeValidator.builder()
						.allowIfSubType("com.ims.")
						.allowIfSubType("java.util.")
						.allowIfSubType("java.time.")
						.build())
				.build();

		RedisCacheConfiguration defaults = RedisCacheConfiguration.defaultCacheConfig()
				.prefixCacheNameWith("ims:")
				.entryTtl(props.cache().defaultTtl())
				.serializeKeysWith(SerializationPair.fromSerializer(StringRedisSerializer.UTF_8))
				.serializeValuesWith(SerializationPair.fromSerializer(json))
				.disableCachingNullValues();

		Map<String, RedisCacheConfiguration> perCache = new HashMap<>();
		props.cache().ttls().forEach((name, ttl) -> perCache.put(name, defaults.entryTtl(ttl)));

		RedisCacheManager manager = new RedisCacheManager(RedisCacheWriter.nonLockingRedisCacheWriter(connectionFactory),
				defaults, perCache) {
			@Override
			protected Cache decorateCache(Cache cache) {
				// puts and evictions happen after the surrounding DB transaction commits (readers never re-cache stale
				// data) and are acknowledged by Redis before the caller continues (see CommitAwareCache)
				return isTransactionAware() ? new CommitAwareCache(cache, errorHandler) : cache;
			}
		};
		manager.setTransactionAware(true);
		return manager;
	}
}
