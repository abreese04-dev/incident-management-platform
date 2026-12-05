package com.ims.analytics;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.ims.incident.Category;
import com.ims.incident.Priority;
import com.ims.incident.Status;
import com.ims.user.UserRef;

/** Exactly the {@code AnalyticsSummary} of docs/api-contract.md. Every map contains every enum key. */
public record AnalyticsSummary(
		int windowDays,
		Instant generatedAt,
		long openIncidents,
		long unassignedIncidents,
		long breachedOpenIncidents,
		long createdInWindow,
		long resolvedInWindow,
		Double slaCompliancePercent,
		Double meanTimeToResolveMinutes,
		Double meanTimeToRespondMinutes,
		Map<Status, Long> byStatus,
		Map<Priority, Long> byPriority,
		Map<Category, Long> byCategory,
		List<DailyVolume> dailyVolume,
		List<AgentWorkload> agentWorkload) {

	/** One UTC calendar day, formatted {@code YYYY-MM-DD}. */
	public record DailyVolume(String date, long created, long resolved) {
	}

	public record AgentWorkload(UserRef agent, long open) {
	}
}
