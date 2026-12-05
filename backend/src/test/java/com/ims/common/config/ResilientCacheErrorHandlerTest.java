package com.ims.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.cache.Cache;
import org.springframework.cache.concurrent.ConcurrentMapCache;
import org.springframework.data.redis.RedisConnectionFailureException;

@ExtendWith(OutputCaptureExtension.class)
class ResilientCacheErrorHandlerTest {

	/** A clock the test moves by hand. */
	static final class MutableClock extends Clock {
		final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-05T12:00:00Z"));

		@Override
		public ZoneOffset getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(java.time.ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now.get();
		}

		void advance(Duration d) {
			now.updateAndGet(i -> i.plus(d));
		}
	}

	final MutableClock clock = new MutableClock();
	final ResilientCacheErrorHandler handler = new ResilientCacheErrorHandler(clock);
	final Cache cache = new ConcurrentMapCache("slaPolicies");
	final RuntimeException down = new RedisConnectionFailureException("Unable to connect to Redis");

	@Test
	void everyOperationSwallowsTheErrorSoTheCallFallsThroughToTheDatabase() {
		assertThatCode(() -> {
			handler.handleCacheGetError(down, cache, "k");
			handler.handleCachePutError(down, cache, "k", "v");
			handler.handleCacheEvictError(down, cache, "k");
			handler.handleCacheClearError(down, cache);
		}).doesNotThrowAnyException();
	}

	@Test
	void logsOneWarningPerMinuteAndReportsHowManyWereSuppressed(CapturedOutput out) {
		handler.handleCacheGetError(down, cache, "k");
		for (int i = 0; i < 5; i++) {
			handler.handleCachePutError(down, cache, "k", "v");
		}
		assertThat(count(out, "continuing without the cache")).isEqualTo(1);
		assertThat(out).contains("Cache get failed on 'slaPolicies'").contains("RedisConnectionFailureException");

		clock.advance(Duration.ofSeconds(59));
		handler.handleCacheEvictError(down, cache, "k");
		assertThat(count(out, "continuing without the cache")).isEqualTo(1);

		clock.advance(Duration.ofSeconds(1));
		handler.handleCacheEvictError(down, cache, "k");
		assertThat(count(out, "continuing without the cache")).isEqualTo(2);
		assertThat(out).contains("6 similar error(s) suppressed");
	}

	private static int count(CharSequence text, String needle) {
		return text.toString().split(java.util.regex.Pattern.quote(needle), -1).length - 1;
	}
}
