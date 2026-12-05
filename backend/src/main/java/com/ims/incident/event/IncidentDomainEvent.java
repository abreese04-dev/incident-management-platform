package com.ims.incident.event;

import java.time.Instant;

import com.ims.incident.Incident;
import com.ims.incident.Priority;
import com.ims.incident.Status;

/**
 * Published (inside the mutating transaction) for every incident change. Listeners that must only act on committed
 * data use {@code @TransactionalEventListener(AFTER_COMMIT)}; the realtime and notification milestone builds on this.
 *
 * @param previousAssigneeId assignee before the change (ASSIGNED only)
 * @param previousStatus     status before the change (STATUS_CHANGED only)
 * @param commentPublic      COMMENTED only: false for internal notes, which must not notify the reporter
 * @param commentAuthorId    COMMENTED only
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
		Long commentAuthorId) {

	public enum Type {
		CREATED, UPDATED, ASSIGNED, STATUS_CHANGED, ESCALATED, COMMENTED
	}

	/** Snapshot of the incident as it is after the change (the entity must already be flushed so version is current). */
	public static IncidentDomainEvent of(Type type, Incident i, Long actorId, Instant occurredAt) {
		return new IncidentDomainEvent(type, i.getId(), i.getReporterId(), i.getAssigneeId(), actorId, occurredAt,
				i.getStatus(), i.getPriority(), i.getVersion(), null, null, null, null);
	}

	public IncidentDomainEvent withPreviousAssignee(Long previousAssigneeId) {
		return new IncidentDomainEvent(type, incidentId, reporterId, assigneeId, actorId, occurredAt, status, priority,
				version, previousAssigneeId, previousStatus, commentPublic, commentAuthorId);
	}

	public IncidentDomainEvent withPreviousStatus(Status previousStatus) {
		return new IncidentDomainEvent(type, incidentId, reporterId, assigneeId, actorId, occurredAt, status, priority,
				version, previousAssigneeId, previousStatus, commentPublic, commentAuthorId);
	}

	public IncidentDomainEvent withComment(boolean isPublic, long authorId) {
		return new IncidentDomainEvent(type, incidentId, reporterId, assigneeId, actorId, occurredAt, status, priority,
				version, previousAssigneeId, previousStatus, isPublic, authorId);
	}
}
