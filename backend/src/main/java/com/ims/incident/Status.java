package com.ims.incident;

import java.util.EnumSet;
import java.util.Set;

public enum Status {
	OPEN, IN_PROGRESS, ON_HOLD, RESOLVED, CLOSED;

	/** Statuses in which the incident still counts as work in progress (SLA clock running). */
	public static final Set<Status> ACTIVE = EnumSet.of(OPEN, IN_PROGRESS, ON_HOLD);

	public boolean isActive() {
		return ACTIVE.contains(this);
	}

	public boolean isDone() {
		return !isActive();
	}
}
