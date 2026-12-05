package com.ims.comment;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import com.ims.user.User;

@Entity
@Table(name = "incident_comments")
public class Comment {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "incident_id", nullable = false)
	private long incidentId;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "author_id", nullable = false)
	private User author;

	@Column(nullable = false, columnDefinition = "text")
	private String body;

	@Column(nullable = false)
	private boolean internal;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	protected Comment() {
	}

	public Comment(long incidentId, User author, String body, boolean internal, Instant createdAt) {
		this.incidentId = incidentId;
		this.author = author;
		this.body = body;
		this.internal = internal;
		this.createdAt = createdAt;
	}

	public Long getId() {
		return id;
	}

	public long getIncidentId() {
		return incidentId;
	}

	public User getAuthor() {
		return author;
	}

	public String getBody() {
		return body;
	}

	public boolean isInternal() {
		return internal;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}
}
