package com.ims.incident;

import java.util.List;

public record IncidentFilter(
		String q,
		List<Status> status,
		List<Priority> priority,
		Category category,
		Long assigneeId,
		Long reporterId,
		boolean unassigned,
		boolean breached,
		boolean mine) {
}
