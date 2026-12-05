package com.ims.sla;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Runs {@link SlaScanner#scan()} on a fixed delay. Disabled with {@code ims.sla.scanner-enabled=false} (the test
 * profile: tests call {@code scan()} themselves), which also switches scheduling off entirely.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "ims.sla.scanner-enabled", havingValue = "true", matchIfMissing = true)
public class SlaScanScheduler {

	private static final Logger log = LoggerFactory.getLogger(SlaScanScheduler.class);

	private final SlaScanner scanner;

	public SlaScanScheduler(SlaScanner scanner) {
		this.scanner = scanner;
	}

	/**
	 * The WebSocket support registers its own TaskScheduler (heartbeats, user registry). Without a bean named
	 * {@code taskScheduler} the scheduling infrastructure could not choose between the two, or would run the scan on
	 * the heartbeat threads; this dedicated one is found by that conventional name.
	 */
	@Bean(destroyMethod = "shutdown")
	public ThreadPoolTaskScheduler taskScheduler() {
		ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
		scheduler.setPoolSize(1);
		scheduler.setThreadNamePrefix("ims-sched-");
		scheduler.setRemoveOnCancelPolicy(true);
		return scheduler;
	}

	@Scheduled(fixedDelayString = "${ims.sla.scan-interval:60s}")
	public void tick() {
		try {
			scanner.scan();
		}
		catch (OptimisticLockingFailureException ex) {
			// an agent edited a candidate while we scanned: the transaction rolled back, the next tick retries
			log.info("SLA scan rolled back because of a concurrent edit; it will be retried on the next tick");
		}
		catch (RuntimeException ex) {
			log.error("SLA scan failed; it will be retried on the next tick", ex);
		}
	}
}
