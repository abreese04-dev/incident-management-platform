package com.ims.notification;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "notifications")
public class Notification {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "user_id", nullable = false, updatable = false)
	private Long userId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 30, updatable = false)
	private NotificationType type;

	@Column(nullable = false, length = 500, updatable = false)
	private String message;

	@Column(name = "incident_id", updatable = false)
	private Long incidentId;

	@Column(name = "read_at")
	private Instant readAt;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	protected Notification() {
	}

	public Notification(long userId, NotificationType type, String message, Long incidentId, Instant createdAt) {
		this.userId = userId;
		this.type = type;
		this.message = message;
		this.incidentId = incidentId;
		this.createdAt = createdAt;
	}

	public Long getId() {
		return id;
	}

	public Long getUserId() {
		return userId;
	}

	public NotificationType getType() {
		return type;
	}

	public String getMessage() {
		return message;
	}

	public Long getIncidentId() {
		return incidentId;
	}

	public Instant getReadAt() {
		return readAt;
	}

	public boolean isRead() {
		return readAt != null;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	/** Idempotent: the first read time is kept. */
	public void markRead(Instant now) {
		if (readAt == null) {
			readAt = now;
		}
	}
}
