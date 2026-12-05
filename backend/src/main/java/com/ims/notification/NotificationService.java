package com.ims.notification;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ims.common.error.NotFoundException;
import com.ims.incident.event.IncidentDomainEvent;
import com.ims.user.Role;
import com.ims.user.User;
import com.ims.user.UserRepository;

@Service
public class NotificationService {

	/** One saved notification and the user it is addressed to (used to push it over the WebSocket after commit). */
	public record Delivery(long userId, NotificationDto notification) {
	}

	private final NotificationRepository notifications;
	private final UserRepository users;
	private final Clock clock;

	public NotificationService(NotificationRepository notifications, UserRepository users, Clock clock) {
		this.notifications = notifications;
		this.users = users;
		this.clock = clock;
	}

	// ------------------------------------------------------------------ REST (caller's own only)

	@Transactional(readOnly = true)
	public Page<NotificationDto> list(long userId, boolean unreadOnly, Pageable pageable) {
		// the order is fixed (newest first), so a client-supplied sort is ignored rather than rejected
		Pageable page = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());
		Page<Notification> found = unreadOnly
				? notifications.findByUserIdAndReadAtIsNullOrderByCreatedAtDescIdDesc(userId, page)
				: notifications.findByUserIdOrderByCreatedAtDescIdDesc(userId, page);
		return found.map(NotificationDto::from);
	}

	@Transactional(readOnly = true)
	public long unreadCount(long userId) {
		return notifications.countByUserIdAndReadAtIsNull(userId);
	}

	/** Someone else's notification is a 404, indistinguishable from a missing one. */
	@Transactional
	public void markRead(long id, long userId) {
		Notification n = notifications.findByIdAndUserId(id, userId)
				.orElseThrow(() -> NotFoundException.of("Notification", id));
		n.markRead(Instant.now(clock));
	}

	@Transactional
	public void markAllRead(long userId) {
		notifications.markAllRead(userId, Instant.now(clock));
	}

	// ------------------------------------------------------------------ creation from domain events

	/**
	 * Creates the notification rows for one incident event. MANDATORY: the rows must commit or roll back together
	 * with the incident change that caused them.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public List<Delivery> createFor(IncidentDomainEvent event) {
		var type = NotificationRules.typeOf(event);
		if (type.isEmpty()) {
			return List.of();
		}
		List<Long> adminIds = NotificationRules.notifiesAdmins(event.type())
				? users.findActiveIdsByRole(Role.ADMIN)
				: List.of();
		Set<Long> candidates = NotificationRules.candidateRecipients(event, adminIds);
		if (candidates.isEmpty()) {
			return List.of();
		}

		// one query for recipients and actor together
		Set<Long> ids = new HashSet<>(candidates);
		if (event.actorId() != null) {
			ids.add(event.actorId());
		}
		Map<Long, User> byId = new HashMap<>();
		users.findAllById(ids).forEach(u -> byId.put(u.getId(), u));
		User actor = event.actorId() == null ? null : byId.get(event.actorId());
		String message = NotificationRules.message(event, actor == null ? null : actor.getFullName());

		List<Delivery> deliveries = new ArrayList<>();
		for (Long recipientId : candidates) {
			User recipient = byId.get(recipientId);
			if (recipient == null || !recipient.isActive()) {
				continue; // deactivated (or vanished) users get nothing
			}
			Notification saved = notifications.save(
					new Notification(recipientId, type.get(), message, event.incidentId(), event.occurredAt()));
			deliveries.add(new Delivery(recipientId, NotificationDto.from(saved)));
		}
		return deliveries;
	}
}
