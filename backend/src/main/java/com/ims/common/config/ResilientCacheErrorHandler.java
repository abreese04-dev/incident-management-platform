package com.ims.common.config;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.interceptor.CacheErrorHandler;

/**
 * The cache is an optimisation, never a dependency: when Redis is down every cache error is swallowed so the call
 * falls through to the method (and so to the database) instead of failing the request. By default Spring rethrows, which
 * made incident creation (it reads the cached SLA policies) fail with a 500 during a Redis outage.
 *
 * <p>Logging is limited to one WARN per minute (with the number of suppressed errors) so an outage does not flood the
 * log with one stack trace per request.
 */
public class ResilientCacheErrorHandler implements CacheErrorHandler {

	private static final Logger log = LoggerFactory.getLogger(ResilientCacheErrorHandler.class);

	static final Duration LOG_INTERVAL = Duration.ofMinutes(1);

	private final Clock clock;
	private final AtomicLong lastLoggedAtMillis = new AtomicLong(Long.MIN_VALUE);
	private final AtomicLong suppressed = new AtomicLong();

	public ResilientCacheErrorHandler(Clock clock) {
		this.clock = clock;
	}

	@Override
	public void handleCacheGetError(RuntimeException e, Cache cache, Object key) {
		report("get", cache, e);
	}

	@Override
	public void handleCachePutError(RuntimeException e, Cache cache, Object key, Object value) {
		report("put", cache, e);
	}

	@Override
	public void handleCacheEvictError(RuntimeException e, Cache cache, Object key) {
		report("evict", cache, e);
	}

	@Override
	public void handleCacheClearError(RuntimeException e, Cache cache) {
		report("clear", cache, e);
	}

	/** Also used for the deferred (after commit) cache writes, which the cache aspect never sees. */
	void report(String operation, Cache cache, RuntimeException e) {
		long now = clock.millis();
		long last = lastLoggedAtMillis.get();
		boolean due = last == Long.MIN_VALUE || now - last >= LOG_INTERVAL.toMillis();
		if (due && lastLoggedAtMillis.compareAndSet(last, now)) {
			long skipped = suppressed.getAndSet(0);
			log.warn("Cache {} failed on '{}' ({}); continuing without the cache{}", operation,
					cache == null ? "?" : cache.getName(), rootMessage(e),
					skipped > 0 ? " [" + skipped + " similar error(s) suppressed since the last warning]" : "");
		}
		else {
			suppressed.incrementAndGet();
		}
	}

	private static String rootMessage(Throwable e) {
		Throwable t = e;
		while (t.getCause() != null && t.getCause() != t) {
			t = t.getCause();
		}
		return t.getClass().getSimpleName() + ": " + t.getMessage();
	}
}
