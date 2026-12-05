package com.ims.incident;

import java.time.Instant;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.ims.sla.SlaState;
import com.ims.user.UserRef;

public final class IncidentDtos {

	private IncidentDtos() {
	}

	public record IncidentSummary(
			long id, String key, String title, Status status, Priority priority, Category category,
			UserRef reporter, UserRef assignee, int escalationLevel, Instant resolutionDueAt,
			SlaState slaState, boolean slaBreached, Instant createdAt, Instant updatedAt, long version) {
	}

	public record IncidentDto(
			long id, String key, String title, Status status, Priority priority, Category category,
			UserRef reporter, UserRef assignee, int escalationLevel, Instant resolutionDueAt,
			SlaState slaState, boolean slaBreached, Instant createdAt, Instant updatedAt, long version,
			String description, Instant responseDueAt, Instant firstResponseAt, Instant resolvedAt,
			Instant closedAt, String resolutionNote) {
	}

	public record CreateIncidentRequest(
			@NotBlank @Size(min = 3, max = 200) String title,
			@NotBlank @Size(max = 10000) String description,
			@NotNull Priority priority,
			@NotNull Category category) {
	}

	public record UpdateIncidentRequest(
			@NotNull Long version,
			@Size(min = 3, max = 200) @Pattern(regexp = ".*\\S.*", message = "must not be blank") String title,
			@Size(min = 1, max = 10000) @Pattern(regexp = "(?s).*\\S.*", message = "must not be blank") String description,
			Priority priority,
			Category category) {
	}

	public record AssignRequest(@NotNull Long version, Long assigneeId) {
	}

	public record TransitionRequest(@NotNull Long version, @NotNull Status targetStatus,
			@Size(max = 5000) String resolutionNote) {
	}

	public record EscalateRequest(@NotNull Long version, @NotBlank @Size(max = 500) String reason) {
	}
}
