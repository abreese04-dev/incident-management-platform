package com.ims.incident;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ims.audit.AuditAction;
import com.ims.audit.AuditEntityType;
import com.ims.audit.AuditService;
import com.ims.auth.CurrentUser;
import com.ims.common.error.BusinessRuleException;
import com.ims.common.error.ConflictException;
import com.ims.common.error.ForbiddenException;
import com.ims.common.error.NotFoundException;
import com.ims.common.error.UnauthenticatedException;
import com.ims.common.error.ValidationFailedException;
import com.ims.common.web.SortSupport;
import com.ims.incident.IncidentDtos.AssignRequest;
import com.ims.incident.IncidentDtos.CreateIncidentRequest;
import com.ims.incident.IncidentDtos.EscalateRequest;
import com.ims.incident.IncidentDtos.IncidentDto;
import com.ims.incident.IncidentDtos.IncidentSummary;
import com.ims.incident.IncidentDtos.TransitionRequest;
import com.ims.incident.IncidentDtos.UpdateIncidentRequest;
import com.ims.incident.event.IncidentDomainEvent;
import com.ims.incident.event.IncidentDomainEvent.Type;
import com.ims.sla.SlaCalculator;
import com.ims.sla.SlaPolicyDto;
import com.ims.sla.SlaPolicyService;
import com.ims.user.User;
import com.ims.user.UserRepository;

/**
 * All incident mutations follow the same recipe, inside one transaction: load (404 if not visible), compare the
 * client's version (409), apply the rule, flush (so the new version is known), write the audit row, publish the
 * domain event, and map to the DTO.
 */
@Service
public class IncidentService {

	static final Set<String> SORTABLE = Set.of("createdAt", "updatedAt", "priority", "status", "resolutionDueAt");

	private final IncidentRepository incidents;
	private final UserRepository users;
	private final SlaPolicyService slaPolicies;
	private final SlaCalculator sla;
	private final AuditService audit;
	private final ApplicationEventPublisher events;
	private final IncidentMapper mapper;
	private final Clock clock;

	public IncidentService(IncidentRepository incidents, UserRepository users, SlaPolicyService slaPolicies,
			SlaCalculator sla, AuditService audit, ApplicationEventPublisher events, IncidentMapper mapper, Clock clock) {
		this.incidents = incidents;
		this.users = users;
		this.slaPolicies = slaPolicies;
		this.sla = sla;
		this.audit = audit;
		this.events = events;
		this.mapper = mapper;
		this.clock = clock;
	}

	// ------------------------------------------------------------------ reads

	@Transactional(readOnly = true)
	public Page<IncidentSummary> list(IncidentFilter filter, Pageable pageable, CurrentUser actor) {
		Pageable page = SortSupport.validated(pageable, SORTABLE, Sort.by(Sort.Direction.DESC, "createdAt"));
		// Long.valueOf: a bare "cond ? Long : long" would unbox the (nullable) filter value and throw an NPE
		Long reporterId = actor.isStaff() ? filter.reporterId() : Long.valueOf(actor.id());
		Long assigneeId = actor.isStaff() && filter.mine() ? Long.valueOf(actor.id()) : filter.assigneeId();
		IncidentFilter resolved = new IncidentFilter(filter.q(), filter.status(), filter.priority(), filter.category(),
				assigneeId, reporterId, filter.unassigned(), filter.breached(), false);
		return incidents.findAll(IncidentSpecifications.matching(resolved, Instant.now(clock)), page)
				.map(mapper::toSummary);
	}

	@Transactional(readOnly = true)
	public IncidentDto get(long id, CurrentUser actor) {
		return mapper.toDto(requireVisible(id, actor));
	}

	/** Loads an incident the caller may see; anything else is a 404 so requesters cannot probe for ids. */
	@Transactional(readOnly = true)
	public Incident requireVisible(long id, CurrentUser actor) {
		Incident incident = incidents.findWithPeopleById(id).orElseThrow(() -> NotFoundException.of("Incident", id));
		if (!actor.isStaff() && !Objects.equals(incident.getReporterId(), actor.id())) {
			throw NotFoundException.of("Incident", id);
		}
		return incident;
	}

	@Transactional(readOnly = true)
	public void requireExists(long id) {
		if (!incidents.existsById(id)) {
			throw NotFoundException.of("Incident", id);
		}
	}

	// ------------------------------------------------------------------ mutations

	@Transactional
	public IncidentDto create(CreateIncidentRequest req, CurrentUser actor) {
		Instant now = Instant.now(clock);
		User reporter = users.findById(actor.id()).orElseThrow(() -> new UnauthenticatedException("Account not found."));
		SlaPolicyDto policy = SlaPolicyDto.forPriority(slaPolicies.findAll(), req.priority());
		Incident incident = new Incident(req.title().trim(), req.description().trim(), req.priority(), req.category(),
				reporter, now, sla.dueAt(now, policy.responseMinutes()), sla.dueAt(now, policy.resolutionMinutes()));
		incidents.saveAndFlush(incident);

		Map<String, Object> details = new LinkedHashMap<>();
		details.put("title", incident.getTitle());
		details.put("priority", incident.getPriority().name());
		details.put("category", incident.getCategory().name());
		auditIncident(actor, AuditAction.INCIDENT_CREATED, incident, details);
		events.publishEvent(IncidentDomainEvent.of(Type.CREATED, incident, actor.id(), now));
		return mapper.toDto(incident);
	}

	@Transactional
	public IncidentDto update(long id, UpdateIncidentRequest req, CurrentUser actor) {
		Incident incident = requireVisible(id, actor);
		checkVersion(incident, req.version());
		if (req.priority() != null && req.priority() != incident.getPriority()) {
			requireSlaStillRunning(incident, "change the priority of");
		}
		Instant now = Instant.now(clock);

		Map<String, Object> changes = new LinkedHashMap<>();
		if (req.title() != null && !req.title().trim().equals(incident.getTitle())) {
			changes.put("title", List.of(incident.getTitle(), req.title().trim()));
			incident.setTitle(req.title().trim());
		}
		if (req.description() != null && !req.description().trim().equals(incident.getDescription())) {
			changes.put("description", "edited"); // bodies can be 10k characters: not worth copying into the audit log
			incident.setDescription(req.description().trim());
		}
		if (req.category() != null && req.category() != incident.getCategory()) {
			changes.put("category", List.of(incident.getCategory().name(), req.category().name()));
			incident.setCategory(req.category());
		}
		if (req.priority() != null && req.priority() != incident.getPriority()) {
			changes.put("priority", List.of(incident.getPriority().name(), req.priority().name()));
			incident.setPriority(req.priority());
			recalculateDueDates(incident);
		}
		if (changes.isEmpty()) {
			return mapper.toDto(incident);
		}

		incident.touch(now);
		incidents.saveAndFlush(incident);
		auditIncident(actor, AuditAction.INCIDENT_UPDATED, incident, Map.of("changes", changes));
		events.publishEvent(IncidentDomainEvent.of(Type.UPDATED, incident, actor.id(), now));
		return mapper.toDto(incident);
	}

	@Transactional
	public IncidentDto assign(long id, AssignRequest req, CurrentUser actor) {
		Incident incident = requireVisible(id, actor);
		checkVersion(incident, req.version());
		Instant now = Instant.now(clock);

		User newAssignee = null;
		if (req.assigneeId() != null) {
			newAssignee = users.findById(req.assigneeId())
					.orElseThrow(() -> new BusinessRuleException("Assignee " + req.assigneeId() + " does not exist."));
			if (!newAssignee.isActive() || !newAssignee.getRole().isStaff()) {
				throw new BusinessRuleException("Assignee must be an active agent or admin.");
			}
		}
		Long previous = incident.getAssigneeId();
		if (Objects.equals(previous, req.assigneeId())) {
			return mapper.toDto(incident);
		}

		incident.setAssignee(newAssignee);
		incident.touch(now);
		incidents.saveAndFlush(incident);

		Map<String, Object> details = new LinkedHashMap<>();
		details.put("from", previous);
		details.put("to", req.assigneeId());
		auditIncident(actor, AuditAction.INCIDENT_ASSIGNED, incident, details);
		events.publishEvent(IncidentDomainEvent.of(Type.ASSIGNED, incident, actor.id(), now).withPreviousAssignee(previous));
		return mapper.toDto(incident);
	}

	@Transactional
	public IncidentDto transition(long id, TransitionRequest req, CurrentUser actor) {
		Incident incident = requireVisible(id, actor);
		Status from = incident.getStatus();
		Status to = req.targetStatus();

		if (!actor.isStaff()) {
			boolean isReporter = Objects.equals(incident.getReporterId(), actor.id());
			if (!isReporter || !StatusTransitions.isReporterMove(from, to)) {
				throw new ForbiddenException("Only staff can make this status change.");
			}
		}
		checkVersion(incident, req.version());
		if (!StatusTransitions.isAllowed(from, to)) {
			throw new ConflictException("INVALID_TRANSITION", "Cannot move an incident from " + from + " to " + to + ".");
		}
		String note = req.resolutionNote() == null ? null : req.resolutionNote().trim();
		if (to == Status.RESOLVED && (note == null || note.isEmpty())) {
			throw new ValidationFailedException("resolutionNote", "must not be blank when resolving an incident");
		}

		Instant now = Instant.now(clock);
		incident.setStatus(to);
		switch (to) {
			case IN_PROGRESS -> {
				if (from == Status.RESOLVED) { // reopen
					incident.setResolved(null, null);
				}
				else if (incident.getFirstResponseAt() == null && isResponder(incident, actor)) {
					incident.setFirstResponseAt(now);
				}
			}
			case RESOLVED -> incident.setResolved(now, note);
			case CLOSED -> incident.setClosedAt(now);
			default -> {
			}
		}
		incident.touch(now);
		incidents.saveAndFlush(incident);

		Map<String, Object> details = new LinkedHashMap<>();
		details.put("from", from.name());
		details.put("to", to.name());
		if (to == Status.RESOLVED) {
			details.put("resolutionNote", note);
		}
		auditIncident(actor, AuditAction.INCIDENT_STATUS_CHANGED, incident, details);
		events.publishEvent(IncidentDomainEvent.of(Type.STATUS_CHANGED, incident, actor.id(), now).withPreviousStatus(from));
		return mapper.toDto(incident);
	}

	@Transactional
	public IncidentDto escalate(long id, EscalateRequest req, CurrentUser actor) {
		Incident incident = requireVisible(id, actor);
		checkVersion(incident, req.version());
		requireSlaStillRunning(incident, "escalate");
		Instant now = Instant.now(clock);

		Priority before = incident.getPriority();
		incident.incrementEscalationLevel();
		incident.setPriority(before.escalated());
		recalculateDueDates(incident);
		incident.touch(now);
		incidents.saveAndFlush(incident);

		Map<String, Object> details = new LinkedHashMap<>();
		details.put("reason", req.reason().trim());
		details.put("level", incident.getEscalationLevel());
		details.put("priority", List.of(before.name(), incident.getPriority().name()));
		auditIncident(actor, AuditAction.INCIDENT_ESCALATED, incident, details);
		events.publishEvent(IncidentDomainEvent.of(Type.ESCALATED, incident, actor.id(), now));
		return mapper.toDto(incident);
	}

	// ------------------------------------------------------------------ helpers

	/** First response = the first public reply (comment or pick-up) by staff other than the reporter. */
	public static boolean isResponder(Incident incident, CurrentUser actor) {
		return actor.isStaff() && !Objects.equals(incident.getReporterId(), actor.id());
	}

	/**
	 * A priority change recalculates the due dates, which decides whether a resolved incident met its SLA. After
	 * resolution that outcome must not be rewritable (a breach could be erased by relaxing the priority), so priority
	 * changes and escalation are refused for RESOLVED and CLOSED incidents (a resolved one can be reopened first).
	 */
	private static void requireSlaStillRunning(Incident incident, String action) {
		if (incident.getStatus().isDone()) {
			throw new BusinessRuleException("Cannot " + action + " a " + incident.getStatus() + " incident: its SLA outcome is already decided.");
		}
	}

	private void checkVersion(Incident incident, long clientVersion) {
		if (incident.getVersion() != clientVersion) {
			throw ConflictException.staleVersion();
		}
	}

	/** Due dates always count from the original createdAt, so repeated priority changes never drift. */
	private void recalculateDueDates(Incident incident) {
		SlaPolicyDto policy = SlaPolicyDto.forPriority(slaPolicies.findAll(), incident.getPriority());
		incident.setDueDates(sla.dueAt(incident.getCreatedAt(), policy.responseMinutes()),
				sla.dueAt(incident.getCreatedAt(), policy.resolutionMinutes()));
	}

	private void auditIncident(CurrentUser actor, AuditAction action, Incident incident, Map<String, Object> details) {
		audit.record(actor.id(), action, AuditEntityType.INCIDENT, incident.getId(), details);
	}
}
