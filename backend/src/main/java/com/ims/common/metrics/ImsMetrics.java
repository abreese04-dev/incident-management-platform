package com.ims.common.metrics;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import org.springframework.stereotype.Component;

import com.ims.incident.Priority;

/**
 * All custom business metrics in one place (names are part of the contract, see docs/api-contract.md "Operations").
 * Meters are registered eagerly so Prometheus exposes them at 0 from the first scrape, which keeps rate() and
 * dashboard panels well-defined before the first event. The common {@code instance} tag is added by the registry
 * (management.metrics.tags.instance).
 */
@Component
public class ImsMetrics {

	private final Map<Priority, Counter> created = new EnumMap<>(Priority.class);
	private final Map<Priority, Counter> resolved = new EnumMap<>(Priority.class);
	private final Map<Priority, Counter> slaBreaches = new EnumMap<>(Priority.class);
	private final Map<Priority, Timer> resolutionTime = new EnumMap<>(Priority.class);
	private final Counter loginSuccess;
	private final Counter loginFailure;
	/** Ids of open STOMP sessions: a set (not a bare counter) so a duplicate disconnect event cannot drift the gauge. */
	private final Set<String> websocketSessions = ConcurrentHashMap.newKeySet();

	public ImsMetrics(MeterRegistry registry) {
		for (Priority p : Priority.values()) {
			String priority = p.name();
			created.put(p, Counter.builder("ims.incidents.reported").description("Incidents created")
					.tag("priority", priority).register(registry));
			resolved.put(p, Counter.builder("ims.incidents.resolved").description("Incidents moved to RESOLVED")
					.tag("priority", priority).register(registry));
			slaBreaches.put(p, Counter.builder("ims.sla.breaches").description("Incidents flagged as SLA breached by the scanner")
					.tag("priority", priority).register(registry));
			resolutionTime.put(p, Timer.builder("ims.incidents.resolution.time")
					.description("Time from creation to RESOLVED").tag("priority", priority).register(registry));
		}
		loginSuccess = Counter.builder("ims.auth.login").description("Login attempts").tag("outcome", "success")
				.register(registry);
		loginFailure = Counter.builder("ims.auth.login").description("Login attempts").tag("outcome", "failure")
				.register(registry);
		Gauge.builder("ims.websocket.sessions", websocketSessions, Set::size)
				.description("Open STOMP sessions on this instance").register(registry);
	}

	public void incidentCreated(Priority priority) {
		created.get(priority).increment();
	}

	public void incidentResolved(Priority priority, Duration timeToResolve) {
		resolved.get(priority).increment();
		resolutionTime.get(priority).record(timeToResolve.isNegative() ? Duration.ZERO : timeToResolve);
	}

	public void slaBreached(Priority priority) {
		slaBreaches.get(priority).increment();
	}

	public void login(boolean success) {
		(success ? loginSuccess : loginFailure).increment();
	}

	public void websocketSessionOpened(String sessionId) {
		websocketSessions.add(sessionId);
	}

	public void websocketSessionClosed(String sessionId) {
		websocketSessions.remove(sessionId);
	}
}
