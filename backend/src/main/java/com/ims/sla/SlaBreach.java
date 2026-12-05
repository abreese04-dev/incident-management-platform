package com.ims.sla;

import java.time.Instant;
import java.util.Optional;

import com.ims.incident.Incident;

/**
 * Which deadline an incident has missed. A missed resolution deadline wins over a missed response deadline (it is the
 * later and more serious one), so each incident is flagged once with the most severe reason.
 */
public record SlaBreach(Type type, Instant dueAt) {

	public enum Type {
		RESPONSE, RESOLUTION
	}

	/** Same predicate as {@code IncidentRepository.findSlaBreachCandidates}, re-checked in memory before mutating. */
	public static Optional<SlaBreach> classify(Incident incident, Instant now) {
		if (!incident.getStatus().isActive() || incident.isSlaBreached()) {
			return Optional.empty();
		}
		if (now.isAfter(incident.getResolutionDueAt())) {
			return Optional.of(new SlaBreach(Type.RESOLUTION, incident.getResolutionDueAt()));
		}
		if (incident.getFirstResponseAt() == null && now.isAfter(incident.getResponseDueAt())) {
			return Optional.of(new SlaBreach(Type.RESPONSE, incident.getResponseDueAt()));
		}
		return Optional.empty();
	}
}
