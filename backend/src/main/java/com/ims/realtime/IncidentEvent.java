package com.ims.realtime;

import java.time.Instant;

import com.ims.incident.IncidentMapper;
import com.ims.incident.Priority;
import com.ims.incident.Status;
import com.ims.incident.event.IncidentDomainEvent;

/** The payload pushed on {@code /topic/incidents} (docs/api-contract.md, "Real-time"). */
public record IncidentEvent(
		IncidentDomainEvent.Type type,
		long incidentId,
		String key,
		Status status,
		Priority priority,
		Long assigneeId,
		long version,
		Long actorId,
		Instant occurredAt) {

	public static IncidentEvent from(IncidentDomainEvent e) {
		return new IncidentEvent(e.type(), e.incidentId(), IncidentMapper.keyOf(e.incidentId()), e.status(), e.priority(),
				e.assigneeId(), e.version(), e.actorId(), e.occurredAt());
	}
}
