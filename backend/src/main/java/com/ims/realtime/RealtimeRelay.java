package com.ims.realtime;

import java.nio.charset.StandardCharsets;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import com.ims.notification.NotificationDto;

import tools.jackson.databind.json.JsonMapper;

/**
 * Subscribed to Redis on every instance: delivers each envelope to the STOMP sessions connected to <em>this</em>
 * instance. The publishing instance receives its own envelope through Redis too, so there is exactly one delivery
 * path whether a client is connected to the publisher or to a peer.
 */
@Component
public class RealtimeRelay implements MessageListener {

	public static final String INCIDENTS_TOPIC = "/topic/incidents";
	public static final String NOTIFICATIONS_QUEUE = "/queue/notifications";

	private static final Logger log = LoggerFactory.getLogger(RealtimeRelay.class);

	private final SimpMessagingTemplate messaging;
	private final JsonMapper json;

	public RealtimeRelay(SimpMessagingTemplate messaging, JsonMapper json) {
		this.messaging = messaging;
		this.json = json;
	}

	@Override
	public void onMessage(Message message, byte[] pattern) {
		try {
			forward(json.readValue(new String(message.getBody(), StandardCharsets.UTF_8), RealtimeEnvelope.class));
		}
		catch (Exception ex) {
			// one malformed or undeliverable message must not stop the subscription
			log.warn("Dropped a malformed realtime message: {}", ex.toString());
		}
	}

	void forward(RealtimeEnvelope envelope) {
		switch (envelope.kind()) {
			case INCIDENT -> messaging.convertAndSend(INCIDENTS_TOPIC, json.treeToValue(envelope.payload(), IncidentEvent.class));
			case NOTIFICATION -> {
				if (envelope.targetUserId() == null) {
					log.warn("Dropped a NOTIFICATION envelope without targetUserId (origin {})", envelope.origin());
					return;
				}
				messaging.convertAndSendToUser(String.valueOf(envelope.targetUserId()), NOTIFICATIONS_QUEUE,
						json.treeToValue(envelope.payload(), NotificationDto.class));
			}
		}
	}
}
