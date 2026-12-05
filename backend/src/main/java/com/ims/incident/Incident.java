package com.ims.incident;

import java.time.Instant;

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
import jakarta.persistence.Version;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.ims.user.User;

@Entity
@Table(name = "incidents")
public class Incident {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false, length = 200)
	private String title;

	@Column(nullable = false, columnDefinition = "text")
	private String description;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private Status status;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 2)
	private Priority priority;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private Category category;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "reporter_id", nullable = false)
	private User reporter;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "assignee_id")
	private User assignee;

	@JdbcTypeCode(SqlTypes.SMALLINT)
	@Column(name = "escalation_level", nullable = false)
	private int escalationLevel;

	@Column(name = "response_due_at", nullable = false)
	private Instant responseDueAt;

	@Column(name = "resolution_due_at", nullable = false)
	private Instant resolutionDueAt;

	@Column(name = "first_response_at")
	private Instant firstResponseAt;

	@Column(name = "resolved_at")
	private Instant resolvedAt;

	@Column(name = "closed_at")
	private Instant closedAt;

	@Column(name = "resolution_note", columnDefinition = "text")
	private String resolutionNote;

	@Column(name = "sla_breached", nullable = false)
	private boolean slaBreached;

	@Version
	private long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected Incident() {
	}

	public Incident(String title, String description, Priority priority, Category category, User reporter,
			Instant createdAt, Instant responseDueAt, Instant resolutionDueAt) {
		this.title = title;
		this.description = description;
		this.status = Status.OPEN;
		this.priority = priority;
		this.category = category;
		this.reporter = reporter;
		this.createdAt = createdAt;
		this.updatedAt = createdAt;
		this.responseDueAt = responseDueAt;
		this.resolutionDueAt = resolutionDueAt;
	}

	public Long getId() {
		return id;
	}

	public String getTitle() {
		return title;
	}

	public String getDescription() {
		return description;
	}

	public Status getStatus() {
		return status;
	}

	public Priority getPriority() {
		return priority;
	}

	public Category getCategory() {
		return category;
	}

	public User getReporter() {
		return reporter;
	}

	public User getAssignee() {
		return assignee;
	}

	public int getEscalationLevel() {
		return escalationLevel;
	}

	public Instant getResponseDueAt() {
		return responseDueAt;
	}

	public Instant getResolutionDueAt() {
		return resolutionDueAt;
	}

	public Instant getFirstResponseAt() {
		return firstResponseAt;
	}

	public Instant getResolvedAt() {
		return resolvedAt;
	}

	public Instant getClosedAt() {
		return closedAt;
	}

	public String getResolutionNote() {
		return resolutionNote;
	}

	public boolean isSlaBreached() {
		return slaBreached;
	}

	public long getVersion() {
		return version;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}

	public Long getReporterId() {
		return reporter.getId();
	}

	public Long getAssigneeId() {
		return assignee == null ? null : assignee.getId();
	}

	public void setTitle(String title) {
		this.title = title;
	}

	public void setDescription(String description) {
		this.description = description;
	}

	public void setCategory(Category category) {
		this.category = category;
	}

	public void setPriority(Priority priority) {
		this.priority = priority;
	}

	public void setAssignee(User assignee) {
		this.assignee = assignee;
	}

	public void setStatus(Status status) {
		this.status = status;
	}

	public void incrementEscalationLevel() {
		this.escalationLevel++;
	}

	public void setDueDates(Instant responseDueAt, Instant resolutionDueAt) {
		this.responseDueAt = responseDueAt;
		this.resolutionDueAt = resolutionDueAt;
	}

	public void setFirstResponseAt(Instant firstResponseAt) {
		this.firstResponseAt = firstResponseAt;
	}

	public void setResolved(Instant resolvedAt, String resolutionNote) {
		this.resolvedAt = resolvedAt;
		this.resolutionNote = resolutionNote;
	}

	public void setClosedAt(Instant closedAt) {
		this.closedAt = closedAt;
	}

	/** SLA scanner: flags the breach and bumps the escalation level (priority and due dates stay as they are). */
	public void markSlaBreached(Instant now) {
		this.slaBreached = true;
		this.escalationLevel++;
		this.updatedAt = now;
	}

	public void touch(Instant now) {
		this.updatedAt = now;
	}
}
