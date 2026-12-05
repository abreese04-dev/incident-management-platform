package com.ims.audit;

import java.time.Instant;
import java.util.Map;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.ims.user.User;

/** Append-only (a DB trigger enforces it); {@code actor} is a read-only association over the same column as {@code actorId}. */
@Entity
@Immutable
@Table(name = "audit_events")
public class AuditEvent {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "actor_id")
	private Long actorId;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "actor_id", insertable = false, updatable = false)
	private User actor;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 40)
	private AuditAction action;

	@Enumerated(EnumType.STRING)
	@Column(name = "entity_type", nullable = false, length = 30)
	private AuditEntityType entityType;

	@Column(name = "entity_id", nullable = false)
	private long entityId;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(nullable = false, columnDefinition = "jsonb")
	private Map<String, Object> details;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	protected AuditEvent() {
	}

	AuditEvent(Long actorId, AuditAction action, AuditEntityType entityType, long entityId, Map<String, Object> details,
			Instant createdAt) {
		this.actorId = actorId;
		this.action = action;
		this.entityType = entityType;
		this.entityId = entityId;
		this.details = details;
		this.createdAt = createdAt;
	}

	public Long getId() {
		return id;
	}

	public Long getActorId() {
		return actorId;
	}

	public User getActor() {
		return actor;
	}

	public AuditAction getAction() {
		return action;
	}

	public AuditEntityType getEntityType() {
		return entityType;
	}

	public long getEntityId() {
		return entityId;
	}

	public Map<String, Object> getDetails() {
		return details;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}
}
