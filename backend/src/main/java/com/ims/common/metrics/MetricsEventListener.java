package com.ims.common.metrics;

import java.time.Duration;

import org.springframework.context.event.EventListener;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import com.ims.incident.Status;
import com.ims.incident.event.IncidentDomainEvent;
import com.ims.incident.event.IncidentDomainEvent.Type;

/**
 * Turns domain and WebSocket events into metrics. Incident counters use AFTER_COMMIT so a rolled-back change is
 * never counted; this keeps metric code out of the services and controllers.
 */
@Component
public class MetricsEventListener {

	private final ImsMetrics metrics;

	public MetricsEventListener(ImsMetrics metrics) {
		this.metrics = metrics;
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onIncidentEvent(IncidentDomainEvent event) {
		if (event.type() == Type.CREATED) {
			metrics.incidentCreated(event.priority());
		}
		else if (event.type() == Type.STATUS_CHANGED && event.status() == Status.RESOLVED) {
			metrics.incidentResolved(event.priority(), Duration.between(event.createdAt(), event.occurredAt()));
		}
		else if (event.type() == Type.SLA_BREACHED) {
			metrics.slaBreached(event.priority());
		}
	}

	@EventListener
	public void onSessionConnected(SessionConnectedEvent event) {
		metrics.websocketSessionOpened(sessionId(event.getMessage()));
	}

	@EventListener
	public void onSessionDisconnect(SessionDisconnectEvent event) {
		metrics.websocketSessionClosed(event.getSessionId());
	}

	private static String sessionId(Message<?> message) {
		return SimpMessageHeaderAccessor.getSessionId(message.getHeaders());
	}
}
