package com.ims.common.config;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.cache.Cache;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Pins the contract that makes cache eviction deterministic (see the class comment of {@link CommitAwareCache}). */
class CommitAwareCacheTest {

	Cache target = mock(Cache.class);
	CommitAwareCache cache = new CommitAwareCache(target);

	@BeforeEach
	void startTransaction() {
		TransactionSynchronizationManager.initSynchronization();
	}

	@AfterEach
	void endTransaction() {
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.clearSynchronization();
		}
	}

	private void commit() {
		for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
			s.afterCommit();
		}
	}

	@Test
	void clearWaitsForTheCommitThenInvalidatesWithTheBlockingCall() {
		cache.clear();
		verifyNoInteractions(target); // a rollback would leave the cache untouched

		commit();

		verify(target).invalidate();
		verify(target, never()).clear(); // clear() is fire-and-forget on Lettuce
	}

	@Test
	void evictWaitsForTheCommitThenUsesEvictIfPresent() {
		cache.evict("k");
		verifyNoInteractions(target);

		commit();

		verify(target).evictIfPresent("k");
		verify(target, never()).evict("k");
	}

	@Test
	void putWaitsForTheCommitThenUsesPutIfAbsent() {
		cache.put("k", "v");
		verifyNoInteractions(target);

		commit();

		verify(target).putIfAbsent("k", "v");
		verify(target, never()).put("k", "v");
	}

	@Test
	void aRedisFailureAfterTheCommitIsHandledInsteadOfFailingTheCommittedRequest() {
		RuntimeException down = new IllegalStateException("redis down");
		org.mockito.Mockito.doThrow(down).when(target).putIfAbsent("k", "v");
		org.mockito.Mockito.doThrow(down).when(target).evictIfPresent("k");
		org.mockito.Mockito.doThrow(down).when(target).invalidate();
		CacheErrorHandler handler = mock(CacheErrorHandler.class);
		CommitAwareCache resilient = new CommitAwareCache(target, handler);

		resilient.put("k", "v");
		resilient.evict("k");
		resilient.clear();
		commit(); // must not throw

		verify(handler).handleCachePutError(down, target, "k", "v");
		verify(handler).handleCacheEvictError(down, target, "k");
		verify(handler).handleCacheClearError(down, target);
	}

	@Test
	void withoutAnErrorHandlerADeferredFailureStillPropagates() {
		org.mockito.Mockito.doThrow(new IllegalStateException("redis down")).when(target).invalidate();
		cache.clear();
		org.assertj.core.api.Assertions.assertThatThrownBy(this::commit).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void outsideATransactionTheBlockingCallsRunImmediately() {
		TransactionSynchronizationManager.clearSynchronization();

		cache.clear();
		cache.evict("k");
		cache.put("k", "v");

		InOrder order = inOrder(target);
		order.verify(target).invalidate();
		order.verify(target).evictIfPresent("k");
		order.verify(target).putIfAbsent("k", "v");
	}
}
