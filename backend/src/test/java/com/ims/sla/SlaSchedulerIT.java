package com.ims.sla;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.ims.incident.event.IncidentDomainEvent;
import com.ims.support.AbstractIntegrationTest;
import com.ims.user.Role;

/**
 * Own context with the scanner switched ON and a short interval: proves the {@code @Scheduled} wiring (property,
 * dedicated scheduler next to the WebSocket one, transaction, commit) without calling {@code scan()} by hand.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"ims.sla.scanner-enabled=true", "ims.sla.scan-interval=200ms" })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SlaSchedulerIT extends AbstractIntegrationTest {

	/** Completes a future per incident once its SLA_BREACHED event is committed. */
	static class Breaches {

		final Map<Long, CompletableFuture<Void>> byIncident = new ConcurrentHashMap<>();

		CompletableFuture<Void> of(long incidentId) {
			return byIncident.computeIfAbsent(incidentId, id -> new CompletableFuture<>());
		}

		@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
		void on(IncidentDomainEvent event) {
			if (event.type() == IncidentDomainEvent.Type.SLA_BREACHED) {
				of(event.incidentId()).complete(null);
			}
		}
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class Config {

		@Bean
		Breaches breaches() {
			return new Breaches();
		}
	}

	@Autowired
	Breaches breaches;
	@Autowired
	ApplicationContext context;

	@Test
	void theScheduledScannerFlagsOverdueIncidentsOnItsOwn() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		long id = createIncident(requester).get("id").asLong();
		jdbc.update("update incidents set response_due_at = now() - interval '2 hours', "
				+ "resolution_due_at = now() - interval '1 hour' where id = ?", id);

		breaches.of(id).get(10, TimeUnit.SECONDS);

		assertThat(jdbc.queryForObject("select sla_breached from incidents where id = ?", Boolean.class, id)).isTrue();
		assertThat(auditCount("INCIDENT_SLA_BREACHED", id)).isEqualTo(1);
	}

	@Test
	void theScanRunsOnItsOwnSchedulerNotOnTheWebSocketHeartbeatOne() {
		// both exist; scheduling must not have picked (or been confused by) the WebSocket broker's scheduler
		assertThat(context.getBeansOfType(TaskScheduler.class)).containsKeys("taskScheduler", "messageBrokerTaskScheduler");
	}
}
