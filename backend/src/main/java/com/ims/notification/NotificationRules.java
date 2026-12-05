package com.ims.notification;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.ims.incident.IncidentMapper;
import com.ims.incident.event.IncidentDomainEvent;
import com.ims.incident.event.IncidentDomainEvent.Type;

/**
 * Pure notification policy (docs/api-contract.md, "Who gets notified"): which event produces which notification
 * type, who the candidate recipients are and what the message says. Filtering by "active" and loading names needs
 * the database and therefore lives in {@link NotificationService}.
 */
public final class NotificationRules {

	private NotificationRules() {
	}

	/** Empty for event types that never notify anybody (CREATED, UPDATED). */
	public static Optional<NotificationType> typeOf(IncidentDomainEvent e) {
		return switch (e.type()) {
			case ASSIGNED -> Optional.of(NotificationType.ASSIGNED);
			case STATUS_CHANGED -> Optional.of(NotificationType.STATUS_CHANGED);
			case COMMENTED -> Boolean.TRUE.equals(e.commentPublic()) ? Optional.of(NotificationType.COMMENT_ADDED)
					: Optional.empty(); // internal notes are staff-only and notify nobody
			case ESCALATED -> Optional.of(NotificationType.ESCALATED);
			case SLA_BREACHED -> Optional.of(NotificationType.SLA_BREACHED);
			case CREATED, UPDATED -> Optional.empty();
		};
	}

	/** True when the (active) admins are recipients, so the caller knows whether to look them up. */
	public static boolean notifiesAdmins(Type type) {
		return type == Type.ESCALATED || type == Type.SLA_BREACHED;
	}

	/**
	 * Recipients before the "active user" filter: deduplicated, in a stable order, and never the actor (a null actor,
	 * as with the SLA scanner, excludes nobody).
	 *
	 * @param adminIds ids of the active admins (only read for event types that notify admins)
	 */
	public static Set<Long> candidateRecipients(IncidentDomainEvent e, Collection<Long> adminIds) {
		Set<Long> recipients = new LinkedHashSet<>();
		switch (e.type()) {
			case ASSIGNED -> add(recipients, e.assigneeId());
			case STATUS_CHANGED -> add(recipients, e.reporterId());
			case COMMENTED -> {
				if (Boolean.TRUE.equals(e.commentPublic())) {
					add(recipients, e.reporterId());
					add(recipients, e.assigneeId());
				}
			}
			case ESCALATED, SLA_BREACHED -> {
				add(recipients, e.assigneeId());
				recipients.addAll(adminIds);
			}
			case CREATED, UPDATED -> {
			}
		}
		if (e.actorId() != null) {
			recipients.remove(e.actorId());
		}
		return recipients;
	}

	/** @param actorName display name of the actor, or null for system events */
	public static String message(IncidentDomainEvent e, String actorName) {
		String key = IncidentMapper.keyOf(e.incidentId());
		String by = actorName == null ? "" : " by " + actorName;
		return switch (e.type()) {
			case ASSIGNED -> key + " was assigned to you" + by;
			case STATUS_CHANGED -> key + " was moved to " + label(e.status()) + by;
			case COMMENTED -> (actorName == null ? "A new comment was added to " : actorName + " commented on ") + key;
			case ESCALATED -> key + " was escalated to " + e.priority() + by;
			case SLA_BREACHED -> key + " (" + e.priority() + ") breached its SLA";
			case CREATED, UPDATED -> key + " was updated";
		};
	}

	private static void add(Set<Long> target, Long id) {
		if (id != null) {
			target.add(id);
		}
	}

	private static String label(Enum<?> value) {
		return Objects.toString(value, "").toLowerCase(Locale.ROOT).replace('_', ' ');
	}
}
