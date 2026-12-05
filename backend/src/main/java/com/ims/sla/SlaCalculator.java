package com.ims.sla;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.springframework.stereotype.Component;

import com.ims.incident.Status;

/** The single definition of SLA due dates and {@code slaState} (see docs/api-contract.md). */
@Component
public class SlaCalculator {

	private final Clock clock;

	public SlaCalculator(Clock clock) {
		this.clock = clock;
	}

	public Instant dueAt(Instant from, int minutes) {
		return from.plus(Duration.ofMinutes(minutes));
	}

	/**
	 * @param resolvedAt  null while unresolved; for a cancelled incident (OPEN to CLOSED) it stays null and
	 *                    {@code closedAt} is used as the completion time
	 */
	public SlaState stateOf(Status status, boolean slaBreached, Instant createdAt, Instant resolutionDueAt,
			Instant resolvedAt, Instant closedAt) {
		if (status.isDone()) {
			Instant completedAt = resolvedAt != null ? resolvedAt : closedAt;
			boolean met = !slaBreached && completedAt != null && !completedAt.isAfter(resolutionDueAt);
			return met ? SlaState.MET : SlaState.BREACHED;
		}
		Instant now = Instant.now(clock);
		if (slaBreached || now.isAfter(resolutionDueAt)) {
			return SlaState.BREACHED;
		}
		Duration window = Duration.between(createdAt, resolutionDueAt);
		Duration remaining = Duration.between(now, resolutionDueAt);
		// "less than 25% of the window remains": remaining < window / 4, compared without division to avoid rounding
		return remaining.multipliedBy(4).compareTo(window) < 0 ? SlaState.AT_RISK : SlaState.ON_TRACK;
	}
}
