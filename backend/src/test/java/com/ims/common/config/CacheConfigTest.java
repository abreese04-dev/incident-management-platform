package com.ims.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.cache.autoconfigure.CacheAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cache.CacheManager;
import org.springframework.cache.support.NoOpCacheManager;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;

/** No Docker needed: only the cache wiring is started, with a mocked Redis connection factory. */
class CacheConfigTest {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(CacheAutoConfiguration.class))
			.withUserConfiguration(CacheConfig.class)
			.withBean(RedisConnectionFactory.class, () -> mock(RedisConnectionFactory.class))
			.withBean(ImsProperties.class, () -> new ImsProperties(new ImsProperties.Jwt("x".repeat(32), Duration.ofMinutes(15), false),
					new ImsProperties.Auth(Duration.ofDays(7), false, Duration.ofSeconds(10)),
					new ImsProperties.Cache(Duration.ofMinutes(10), Map.of("analytics", Duration.ofSeconds(30))),
					new ImsProperties.Sla(false, Duration.ofSeconds(60)), new ImsProperties.Websocket(List.of()), new ImsProperties.Demo(List.of()), "test"));

	@Test
	void usesRedisByDefault() {
		runner.run(ctx -> {
			assertThat(ctx).hasSingleBean(CacheManager.class);
			assertThat(ctx.getBean(CacheManager.class)).isInstanceOf(RedisCacheManager.class);
			assertThat(ctx.getBean(CacheManager.class).getCache("analytics")).isInstanceOf(CommitAwareCache.class);
		});
	}

	@Test
	void usesRedisWhenExplicitlyConfigured() {
		runner.withPropertyValues("spring.cache.type=redis")
				.run(ctx -> assertThat(ctx.getBean(CacheManager.class)).isInstanceOf(RedisCacheManager.class));
	}

	@Test
	void backsOffForCacheTypeNoneSoBenchmarksCanRunWithoutCaching() {
		runner.withPropertyValues("spring.cache.type=none").run(ctx -> {
			assertThat(ctx).hasSingleBean(CacheManager.class);
			assertThat(ctx.getBean(CacheManager.class)).isInstanceOf(NoOpCacheManager.class);
			// a no-op cache accepts reads and writes but never stores anything
			var cache = ctx.getBean(CacheManager.class).getCache("analytics");
			cache.put(30, "value");
			assertThat(cache.get(30)).isNull();
		});
	}
}
