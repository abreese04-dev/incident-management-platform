package com.ims.realtime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.ims.common.config.ImsProperties;
import com.ims.incident.event.IncidentDomainEvent;
import com.ims.notification.NotificationService.Delivery;
import com.ims.notification.NotificationsCreated;
import com.ims.realtime.RealtimeEnvelope.Kind;

import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes committed changes to the Redis channel {@code ims:events} (ADR 7). AFTER_COMMIT means a rolled-back
 * transaction never produces a phantom push. Redis is best effort: the notification rows are already persisted, so
 * a failed publish costs a live push, not data, and must never fail the request that already committed (an
 * exception from an after-commit callback would otherwise reach the caller).
 */
@Component
public class RealtimePublisher {

	private static final Logger log = LoggerFactory.getLogger(RealtimePublisher.class);

	private final StringRedisTemplate redis;
	private final JsonMapper json;
	private final String instanceId;

	public RealtimePublisher(StringRedisTemplate redis, JsonMapper json, ImsProperties props) {
		this.redis = redis;
		this.json = json;
		this.instanceId = props.instanceId();
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onIncidentEvent(IncidentDomainEvent event) {
		publish(new RealtimeEnvelope(Kind.INCIDENT, null, json.valueToTree(IncidentEvent.from(event)), instanceId));
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onNotificationsCreated(NotificationsCreated event) {
		for (Delivery d : event.deliveries()) {
			publish(new RealtimeEnvelope(Kind.NOTIFICATION, d.userId(), json.valueToTree(d.notification()), instanceId));
		}
	}

	private void publish(RealtimeEnvelope envelope) {
		try {
			redis.convertAndSend(RealtimeEnvelope.CHANNEL, json.writeValueAsString(envelope));
		}
		catch (Exception ex) {
			log.warn("Could not publish a {} event to Redis channel {}; connected clients miss this push "
					+ "(notifications stay persisted): {}", envelope.kind(), RealtimeEnvelope.CHANNEL, ex.toString());
		}
	}
}
