package com.ims.incident;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.ims.audit.AuditEntityType;
import com.ims.audit.AuditEventDto;
import com.ims.audit.AuditQueryService;
import com.ims.auth.CurrentUser;
import com.ims.common.web.PageResponse;
import com.ims.incident.IncidentDtos.AssignRequest;
import com.ims.incident.IncidentDtos.CreateIncidentRequest;
import com.ims.incident.IncidentDtos.EscalateRequest;
import com.ims.incident.IncidentDtos.IncidentDto;
import com.ims.incident.IncidentDtos.IncidentSummary;
import com.ims.incident.IncidentDtos.TransitionRequest;
import com.ims.incident.IncidentDtos.UpdateIncidentRequest;

@RestController
@RequestMapping("/api/incidents")
public class IncidentController {

	private static final String STAFF = "hasAnyRole('ADMIN','AGENT')";

	private final IncidentService service;
	private final AuditQueryService auditQueries;

	public IncidentController(IncidentService service, AuditQueryService auditQueries) {
		this.service = service;
		this.auditQueries = auditQueries;
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public IncidentDto create(@Valid @RequestBody CreateIncidentRequest request, @AuthenticationPrincipal Jwt jwt) {
		return service.create(request, CurrentUser.of(jwt));
	}

	@GetMapping
	public PageResponse<IncidentSummary> list(
			@RequestParam(required = false) String q,
			@RequestParam(required = false) List<Status> status,
			@RequestParam(required = false) List<Priority> priority,
			@RequestParam(required = false) Category category,
			@RequestParam(required = false) Long assigneeId,
			@RequestParam(required = false) Long reporterId,
			@RequestParam(defaultValue = "false") boolean unassigned,
			@RequestParam(defaultValue = "false") boolean breached,
			@RequestParam(defaultValue = "false") boolean mine,
			Pageable pageable,
			@AuthenticationPrincipal Jwt jwt) {
		IncidentFilter filter = new IncidentFilter(q, status, priority, category, assigneeId, reporterId, unassigned,
				breached, mine);
		return PageResponse.of(service.list(filter, pageable, CurrentUser.of(jwt)), s -> s);
	}

	@GetMapping("/{id}")
	public IncidentDto get(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
		return service.get(id, CurrentUser.of(jwt));
	}

	@PatchMapping("/{id}")
	@PreAuthorize(STAFF)
	public IncidentDto update(@PathVariable long id, @Valid @RequestBody UpdateIncidentRequest request,
			@AuthenticationPrincipal Jwt jwt) {
		return service.update(id, request, CurrentUser.of(jwt));
	}

	@PostMapping("/{id}/assign")
	@PreAuthorize(STAFF)
	public IncidentDto assign(@PathVariable long id, @Valid @RequestBody AssignRequest request,
			@AuthenticationPrincipal Jwt jwt) {
		return service.assign(id, request, CurrentUser.of(jwt));
	}

	/** Open to every role: the service restricts non-staff to the reporter's confirm/reopen on their own incident. */
	@PostMapping("/{id}/transition")
	public IncidentDto transition(@PathVariable long id, @Valid @RequestBody TransitionRequest request,
			@AuthenticationPrincipal Jwt jwt) {
		return service.transition(id, request, CurrentUser.of(jwt));
	}

	@PostMapping("/{id}/escalate")
	@PreAuthorize(STAFF)
	public IncidentDto escalate(@PathVariable long id, @Valid @RequestBody EscalateRequest request,
			@AuthenticationPrincipal Jwt jwt) {
		return service.escalate(id, request, CurrentUser.of(jwt));
	}

	@GetMapping("/{id}/history")
	@PreAuthorize(STAFF)
	public List<AuditEventDto> history(@PathVariable long id) {
		service.requireExists(id);
		return auditQueries.historyOf(AuditEntityType.INCIDENT, id);
	}
}
