package com.ims.incident;

import static com.ims.incident.Status.CLOSED;
import static com.ims.incident.Status.IN_PROGRESS;
import static com.ims.incident.Status.ON_HOLD;
import static com.ims.incident.Status.OPEN;
import static com.ims.incident.Status.RESOLVED;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** The incident status machine as a transition table; the only place that knows which moves are legal. */
public final class StatusTransitions {

	private static final Map<Status, Set<Status>> ALLOWED = new EnumMap<>(Status.class);

	static {
		ALLOWED.put(OPEN, EnumSet.of(IN_PROGRESS, CLOSED));
		ALLOWED.put(IN_PROGRESS, EnumSet.of(ON_HOLD, RESOLVED));
		ALLOWED.put(ON_HOLD, EnumSet.of(IN_PROGRESS));
		ALLOWED.put(RESOLVED, EnumSet.of(CLOSED, IN_PROGRESS));
		ALLOWED.put(CLOSED, EnumSet.noneOf(Status.class));
	}

	private StatusTransitions() {
	}

	public static boolean isAllowed(Status from, Status to) {
		return ALLOWED.get(from).contains(to);
	}

	public static Set<Status> targetsFrom(Status from) {
		return Set.copyOf(ALLOWED.get(from));
	}

	/**
	 * The two moves the reporter may make on their own incident, whatever their role: confirm the fix (close) or
	 * reopen it. Everything else is staff-only.
	 */
	public static boolean isReporterMove(Status from, Status to) {
		return from == RESOLVED && (to == CLOSED || to == IN_PROGRESS);
	}
}
