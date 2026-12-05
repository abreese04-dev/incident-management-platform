package com.ims.common.config;

import org.springframework.cache.Cache;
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

	public CommitAwareCache(Cache targetCache) {
		super(targetCache);
	}

	@Override
	public void put(Object key, Object value) {
		afterCommitOrNow(() -> getTargetCache().putIfAbsent(key, value));
	}

	@Override
	public void evict(Object key) {
		afterCommitOrNow(() -> getTargetCache().evictIfPresent(key));
	}

	@Override
	public void clear() {
		afterCommitOrNow(() -> getTargetCache().invalidate());
	}

	private static void afterCommitOrNow(Runnable action) {
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					action.run();
				}
			});
		}
		else {
			action.run();
		}
	}
}
