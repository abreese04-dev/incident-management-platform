package com.ims.incident;

import org.springframework.stereotype.Component;

import com.ims.incident.IncidentDtos.IncidentDto;
import com.ims.incident.IncidentDtos.IncidentSummary;
import com.ims.sla.SlaCalculator;
import com.ims.sla.SlaState;
import com.ims.user.UserRef;

@Component
public class IncidentMapper {

	private final SlaCalculator sla;

	public IncidentMapper(SlaCalculator sla) {
		this.sla = sla;
	}

	public static String keyOf(long id) {
		return "INC-" + id;
	}

	public IncidentSummary toSummary(Incident i) {
		return new IncidentSummary(i.getId(), keyOf(i.getId()), i.getTitle(), i.getStatus(), i.getPriority(),
				i.getCategory(), UserRef.from(i.getReporter()), UserRef.from(i.getAssignee()), i.getEscalationLevel(),
				i.getResolutionDueAt(), slaStateOf(i), i.isSlaBreached(), i.getCreatedAt(), i.getUpdatedAt(), i.getVersion());
	}

	public IncidentDto toDto(Incident i) {
		return new IncidentDto(i.getId(), keyOf(i.getId()), i.getTitle(), i.getStatus(), i.getPriority(), i.getCategory(),
				UserRef.from(i.getReporter()), UserRef.from(i.getAssignee()), i.getEscalationLevel(), i.getResolutionDueAt(),
				slaStateOf(i), i.isSlaBreached(), i.getCreatedAt(), i.getUpdatedAt(), i.getVersion(), i.getDescription(),
				i.getResponseDueAt(), i.getFirstResponseAt(), i.getResolvedAt(), i.getClosedAt(), i.getResolutionNote());
	}

	private SlaState slaStateOf(Incident i) {
		return sla.stateOf(i.getStatus(), i.isSlaBreached(), i.getCreatedAt(), i.getResolutionDueAt(), i.getResolvedAt(),
				i.getClosedAt());
	}
}
