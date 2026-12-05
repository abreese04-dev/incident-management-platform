package com.ims.common.config;

import java.util.function.Consumer;

import org.springframework.cache.Cache;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.transaction.TransactionAwareCacheDecorator;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * A transaction-aware cache whose writes are visible in Redis <b>before the HTTP response is returned</b>.
 *
 * <p>Why not the stock {@link TransactionAwareCacheDecorator}: it defers {@code put}, {@code evict} and {@code clear}
 * to after the commit (good), but then calls the same-named methods on the target cache. On Lettuce,
 * {@code RedisCache.put/evict/clear} (Spring Data Redis 4) are fire-and-forget: the command is sent on the async
 * connection and the call returns without waiting for it. Only {@code putIfAbsent}, {@code evictIfPresent} and
 * {@code invalidate} block until Redis has answered. So an {@code @CacheEvict(allEntries = true)} method returned to
 * its caller (and the response left) while the {@code DEL} was still in flight. Spring's {@code Cache} contract
 * documents this: {@code clear()} "may be performed in an asynchronous or deferred fashion", {@code invalidate()}
 * guarantees immediate removal, and the cache aspect only calls {@code invalidate()} for
 * {@code beforeInvocation = true} (which cannot be used here: it runs before the commit, so a concurrent reader could
 * re-cache the old data).
 *
 * <p>This decorator keeps the after-commit timing and swaps in the blocking variants.
 */
public class CommitAwareCache extends TransactionAwareCacheDecorator {

	private final CacheErrorHandler errorHandler;

	/** Deferred failures propagate to the committing caller (use the two-argument constructor to contain them). */
	public CommitAwareCache(Cache targetCache) {
		this(targetCache, null);
	}

	/**
	 * @param errorHandler receives failures of the deferred (after commit) writes. By then the transaction is already
	 *                     committed, so a thrown exception would turn a successful request into a 500 (for example
	 *                     during a Redis outage). {@code null} keeps the exception.
	 */
	public CommitAwareCache(Cache targetCache, CacheErrorHandler errorHandler) {
		super(targetCache);
		this.errorHandler = errorHandler;
	}

	@Override
	public void put(Object key, Object value) {
		afterCommitOrNow(() -> getTargetCache().putIfAbsent(key, value),
				e -> errorHandler.handleCachePutError(e, getTargetCache(), key, value));
	}

	@Override
	public void evict(Object key) {
		afterCommitOrNow(() -> getTargetCache().evictIfPresent(key),
				e -> errorHandler.handleCacheEvictError(e, getTargetCache(), key));
	}

	@Override
	public void clear() {
		afterCommitOrNow(() -> getTargetCache().invalidate(), e -> errorHandler.handleCacheClearError(e, getTargetCache()));
	}

	private void afterCommitOrNow(Runnable action, Consumer<RuntimeException> onDeferredFailure) {
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					try {
						action.run();
					}
					catch (RuntimeException e) {
						if (errorHandler == null) {
							throw e;
						}
						onDeferredFailure.accept(e);
					}
				}
			});
		}
		else {
			// no transaction: the cache aspect that called us applies the CacheErrorHandler to a thrown exception
			action.run();
		}
	}
}
