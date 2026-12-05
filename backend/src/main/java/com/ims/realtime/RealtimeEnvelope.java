package com.ims.realtime;

import tools.jackson.databind.JsonNode;

/**
 * What travels over the Redis channel {@link #CHANNEL}: one JSON document per event, consumed by every backend
 * instance (including the one that produced it).
 *
 * @param kind         decides how the payload is typed and where it is delivered
 * @param targetUserId NOTIFICATION only: the user whose {@code /user/queue/notifications} receives the payload
 * @param payload      an {@link IncidentEvent} or a NotificationDto, as JSON
 * @param origin       {@code ims.instance-id} of the publisher (diagnostics only)
 */
public record RealtimeEnvelope(Kind kind, Long targetUserId, JsonNode payload, String origin) {

	public static final String CHANNEL = "ims:events";

	public enum Kind {
		INCIDENT, NOTIFICATION
	}
}
