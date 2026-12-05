package com.ims.notification;

import java.util.List;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.ims.incident.event.IncidentDomainEvent;
import com.ims.notification.NotificationService.Delivery;

/**
 * Plain (synchronous) listener on purpose: it runs inside the publishing transaction, so the notification rows
 * commit or roll back together with the incident change and the audit row.
 */
@Component
public class NotificationEventListener {

	private final NotificationService service;
	private final ApplicationEventPublisher publisher;

	public NotificationEventListener(NotificationService service, ApplicationEventPublisher publisher) {
		this.service = service;
		this.publisher = publisher;
	}

	@EventListener
	public void onIncidentEvent(IncidentDomainEvent event) {
		List<Delivery> deliveries = service.createFor(event);
		if (!deliveries.isEmpty()) {
			publisher.publishEvent(new NotificationsCreated(deliveries));
		}
	}
}
