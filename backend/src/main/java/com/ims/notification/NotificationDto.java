package com.ims.notification;

import java.time.Instant;

public record NotificationDto(long id, NotificationType type, String message, Long incidentId, boolean read,
		Instant createdAt) {

	public static NotificationDto from(Notification n) {
		return new NotificationDto(n.getId(), n.getType(), n.getMessage(), n.getIncidentId(), n.isRead(), n.getCreatedAt());
	}
}
