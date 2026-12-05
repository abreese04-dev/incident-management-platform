package com.ims.sla;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.ims.incident.Priority;

@Entity
@Table(name = "sla_policies")
public class SlaPolicy {

	@Id
	@Enumerated(EnumType.STRING)
	@Column(length = 2)
	private Priority priority;

	@Column(name = "response_minutes", nullable = false)
	private int responseMinutes;

	@Column(name = "resolution_minutes", nullable = false)
	private int resolutionMinutes;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected SlaPolicy() {
	}

	public Priority getPriority() {
		return priority;
	}

	public int getResponseMinutes() {
		return responseMinutes;
	}

	public int getResolutionMinutes() {
		return resolutionMinutes;
	}

	public void update(int responseMinutes, int resolutionMinutes, Instant now) {
		this.responseMinutes = responseMinutes;
		this.resolutionMinutes = resolutionMinutes;
		this.updatedAt = now;
	}
}
