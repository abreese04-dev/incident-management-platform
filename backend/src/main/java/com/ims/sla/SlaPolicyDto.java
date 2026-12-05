package com.ims.sla;

import java.util.List;

import com.ims.incident.Priority;

public record SlaPolicyDto(Priority priority, int responseMinutes, int resolutionMinutes) {

	public static SlaPolicyDto from(SlaPolicy p) {
		return new SlaPolicyDto(p.getPriority(), p.getResponseMinutes(), p.getResolutionMinutes());
	}

	public static SlaPolicyDto forPriority(List<SlaPolicyDto> policies, Priority priority) {
		return policies.stream().filter(p -> p.priority() == priority).findFirst()
				.orElseThrow(() -> new IllegalStateException("No SLA policy configured for " + priority));
	}
}
