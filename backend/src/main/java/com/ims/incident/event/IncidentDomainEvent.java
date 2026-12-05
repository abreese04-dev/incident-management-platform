package com.ims.incident.event;

import java.time.Instant;

import com.ims.incident.Incident;
import com.ims.incident.Priority;
import com.ims.incident.Status;

/**
 * Published (inside the mutating transaction) for every incident change. Listeners that must write to the database
 * in the same transaction (notifications) use a plain {@code @EventListener}; listeners that must only act on
 * committed data (real-time fan-out, metrics) use {@code @TransactionalEventListener(AFTER_COMMIT)}.
 *
 * @param actorId            null for system-originated events (SLA_BREACHED from the scanner)
 * @param previousAssigneeId assignee before the change (ASSIGNED only)
 * @param previousStatus     status before the change (STATUS_CHANGED only)
 * @param commentPublic      COMMENTED only: false for internal notes, which must not notify the reporter
 * @param commentAuthorId    COMMENTED only
 * @param createdAt          when the incident was created (the resolution-time metric is measured from it)
 */
public record IncidentDomainEvent(
		Type type,
		long incidentId,
		long reporterId,
		Long assigneeId,
		Long actorId,
		Instant occurredAt,
		Status status,
		Priority priority,
		long version,
		Long previousAssigneeId,
		Status previousStatus,
		Boolean commentPublic,
		Long commentAuthorId,
		Instant createdAt) {

	public enum Type {
		CREATED, UPDATED, ASSIGNED, STATUS_CHANGED, ESCALATED, COMMENTED, SLA_BREACHED
	}

	/** Snapshot of the incident as it is after the change (the entity must already be flushed so version is current). */
	public static IncidentDomainEvent of(Type type, Incident i, Long actorId, Instant occurredAt) {
		return new IncidentDomainEvent(type, i.getId(), i.getReporterId(), i.getAssigneeId(), actorId, occurredAt,
				i.getStatus(), i.getPriority(), i.getVersion(), null, null, null, null, i.getCreatedAt());
	}

	public IncidentDomainEvent withPreviousAssignee(Long previousAssigneeId) {
		return new IncidentDomainEvent(type, incidentId, reporterId, assigneeId, actorId, occurredAt, status, priority,
				version, previousAssigneeId, previousStatus, commentPublic, commentAuthorId, createdAt);
	}

	public IncidentDomainEvent withPreviousStatus(Status previousStatus) {
		return new IncidentDomainEvent(type, incidentId, reporterId, assigneeId, actorId, occurredAt, status, priority,
				version, previousAssigneeId, previousStatus, commentPublic, commentAuthorId, createdAt);
	}

	public IncidentDomainEvent withComment(boolean isPublic, long authorId) {
		return new IncidentDomainEvent(type, incidentId, reporterId, assigneeId, actorId, occurredAt, status, priority,
				version, previousAssigneeId, previousStatus, isPublic, authorId, createdAt);
	}
}
