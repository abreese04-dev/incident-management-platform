package com.ims.common.config;

import java.util.HashMap;
import java.util.Map;

import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator;

@Configuration(proxyBeanMethods = false)
@EnableCaching
public class CacheConfig {

	@Bean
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

		return RedisCacheManager.builder(connectionFactory)
				.cacheDefaults(defaults)
				.withInitialCacheConfigurations(perCache)
				// puts and evictions happen after the surrounding DB transaction commits, so readers never re-cache stale data
				.transactionAware()
				.build();
	}
}
