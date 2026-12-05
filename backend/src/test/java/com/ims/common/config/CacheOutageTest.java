package com.ims.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import com.ims.support.Fixtures;

/**
 * A Redis outage must not fail requests that merely use the cache (incident creation reads the cached SLA policies).
 * No Docker: the real {@link CacheConfig} runs against a connection factory that refuses every connection, which is
 * what a stopped Redis looks like to the cache layer. (A test that stops the shared Redis container would disturb
 * every other integration test in the same context, so it is deliberately not done here.)
 */
class CacheOutageTest {

	/** Stands in for SlaPolicyService: a cached read and an evicting write. */
	public static class Policies {
		private final AtomicInteger databaseReads = new AtomicInteger();

		public int databaseReads() {
			return databaseReads.get();
		}

		@Cacheable("slaPolicies")
		public List<String> findAll() {
			databaseReads.incrementAndGet();
			return new ArrayList<>(List.of("P1", "P2"));
		}

		@CacheEvict(cacheNames = "slaPolicies", allEntries = true)
		public void update() {
		}
	}

	/** Begin/commit do nothing but the synchronizations run, like they do for the JPA transaction manager. */
	static class NoopTransactionManager extends AbstractPlatformTransactionManager {
		@Override
		protected Object doGetTransaction() {
			return new Object();
		}

		@Override
		protected void doBegin(Object transaction, TransactionDefinition definition) {
		}

		@Override
		protected void doCommit(DefaultTransactionStatus status) {
		}

		@Override
		protected void doRollback(DefaultTransactionStatus status) {
		}
	}

	@Configuration(proxyBeanMethods = false)
	static class Beans {
		@Bean
		Policies policies() {
			return new Policies();
		}

		@Bean
		RedisConnectionFactory redisConnectionFactory() {
			RedisConnectionFactory factory = mock(RedisConnectionFactory.class);
			when(factory.getConnection()).thenThrow(new RedisConnectionFailureException("Unable to connect to Redis"));
			return factory;
		}

		@Bean
		ImsProperties imsProperties() {
			return Fixtures.props();
		}

		@Bean
		PlatformTransactionManager transactionManager() {
			return new NoopTransactionManager();
		}
	}

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withUserConfiguration(CacheConfig.class, Beans.class);

	@Test
	void cachedReadsFallThroughToTheMethodWhileRedisIsDown() {
		runner.run(ctx -> {
			Policies policies = ctx.getBean(Policies.class);

			assertThat(policies.findAll()).containsExactly("P1", "P2");
			assertThat(policies.findAll()).containsExactly("P1", "P2");

			assertThat(policies.databaseReads()).isEqualTo(2); // nothing could be cached, but nothing failed either
		});
	}

	@Test
	void theDeferredPutAndEvictAfterCommitDoNotFailACommittedTransaction() {
		runner.run(ctx -> {
			Policies policies = ctx.getBean(Policies.class);
			TransactionTemplate tx = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));

			assertThatCode(() -> tx.executeWithoutResult(s -> {
				policies.findAll(); // get fails (handled), the put is deferred to afterCommit and fails there (handled)
				policies.update(); // the eviction is deferred to afterCommit and fails there (handled)
			})).doesNotThrowAnyException();
			assertThat(policies.databaseReads()).isEqualTo(1);
		});
	}

	@Test
	void evictionOutsideATransactionIsAlsoHandled() {
		runner.run(ctx -> assertThatCode(() -> ctx.getBean(Policies.class).update()).doesNotThrowAnyException());
	}
}
