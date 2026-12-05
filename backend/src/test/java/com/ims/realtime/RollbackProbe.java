package com.ims.realtime;

import java.time.Instant;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.ims.incident.Incident;
import com.ims.incident.IncidentRepository;
import com.ims.incident.event.IncidentDomainEvent;

/**
 * Test-only (component-scanned from src/test): publishes a domain event inside a transaction and then fails, the
 * way a service would when something after the {@code publishEvent} call throws. Everything the synchronous
 * listeners wrote (notification rows) must roll back and nothing may reach Redis or the WebSocket.
 */
@Component
public class RollbackProbe {

	private final IncidentRepository incidents;
	private final ApplicationEventPublisher events;

	public RollbackProbe(IncidentRepository incidents, ApplicationEventPublisher events) {
		this.incidents = incidents;
		this.events = events;
	}

	@Transactional
	public void publishThenFail(long incidentId, IncidentDomainEvent.Type type, long actorId) {
		Incident incident = incidents.findWithPeopleById(incidentId).orElseThrow();
		events.publishEvent(IncidentDomainEvent.of(type, incident, actorId, Instant.now()));
		throw new IllegalStateException("simulated failure after the event was published");
	}
}
