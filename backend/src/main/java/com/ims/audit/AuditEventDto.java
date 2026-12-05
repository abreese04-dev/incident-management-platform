package com.ims.audit;

import java.time.Instant;
import java.util.Map;

import com.ims.user.UserRef;

public record AuditEventDto(long id, UserRef actor, AuditAction action, AuditEntityType entityType, long entityId,
		Map<String, Object> details, Instant createdAt) {

	public static AuditEventDto from(AuditEvent e) {
		return new AuditEventDto(e.getId(), UserRef.from(e.getActor()), e.getAction(), e.getEntityType(), e.getEntityId(),
				e.getDetails(), e.getCreatedAt());
	}
}
