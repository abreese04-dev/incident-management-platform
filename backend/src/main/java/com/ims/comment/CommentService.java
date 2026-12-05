package com.ims.comment;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManager;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ims.audit.AuditAction;
import com.ims.audit.AuditEntityType;
import com.ims.audit.AuditService;
import com.ims.auth.CurrentUser;
import com.ims.comment.CommentDtos.CommentDto;
import com.ims.comment.CommentDtos.CreateCommentRequest;
import com.ims.common.error.ForbiddenException;
import com.ims.common.error.UnauthenticatedException;
import com.ims.incident.Incident;
import com.ims.incident.IncidentRepository;
import com.ims.incident.IncidentService;
import com.ims.incident.event.IncidentDomainEvent;
import com.ims.user.User;
import com.ims.user.UserRepository;

@Service
public class CommentService {

	private final CommentRepository comments;
	private final IncidentRepository incidents;
	private final IncidentService incidentService;
	private final UserRepository users;
	private final AuditService audit;
	private final ApplicationEventPublisher events;
	private final Clock clock;
	private final EntityManager entityManager;

	public CommentService(CommentRepository comments, IncidentRepository incidents, IncidentService incidentService,
			UserRepository users, AuditService audit, ApplicationEventPublisher events, Clock clock,
			EntityManager entityManager) {
		this.comments = comments;
		this.incidents = incidents;
		this.incidentService = incidentService;
		this.users = users;
		this.audit = audit;
		this.events = events;
		this.clock = clock;
		this.entityManager = entityManager;
	}

	@Transactional(readOnly = true)
	public List<CommentDto> list(long incidentId, CurrentUser actor) {
		incidentService.requireVisible(incidentId, actor);
		List<Comment> found = actor.isStaff()
				? comments.findByIncidentIdOrderByCreatedAtAscIdAsc(incidentId)
				: comments.findByIncidentIdAndInternalFalseOrderByCreatedAtAscIdAsc(incidentId);
		return found.stream().map(CommentDto::from).toList();
	}

	@Transactional
	public CommentDto create(long incidentId, CreateCommentRequest req, CurrentUser actor) {
		Incident incident = incidentService.requireVisible(incidentId, actor);
		if (req.internal() && !actor.isStaff()) {
			throw new ForbiddenException("Only staff can post internal notes.");
		}
		Instant now = Instant.now(clock);
		User author = users.findById(actor.id()).orElseThrow(() -> new UnauthenticatedException("Account not found."));
		Comment comment = comments.saveAndFlush(new Comment(incidentId, author, req.body().trim(), req.internal(), now));

		boolean firstResponse = !req.internal() && incident.getFirstResponseAt() == null
				&& IncidentService.isResponder(incident, actor);
		if (firstResponse) {
			// Conditional bulk update that does NOT bump the version (tradeoff: other clients holding the incident keep
			// a valid version although first_response_at changed under them; they see it on their next load or push).
			// In exchange, posting a comment can never fail with STALE_VERSION. Refreshing the managed entity makes sure
			// the stale in-memory value (null) is never written back by a later flush.
			firstResponse = incidents.markFirstResponse(incidentId, now) == 1;
			entityManager.refresh(incident);
		}

		Map<String, Object> details = new LinkedHashMap<>();
		details.put("commentId", comment.getId());
		details.put("internal", comment.isInternal());
		details.put("firstResponse", firstResponse);
		audit.record(actor.id(), AuditAction.COMMENT_ADDED, AuditEntityType.INCIDENT, incidentId, details);
		events.publishEvent(IncidentDomainEvent.of(IncidentDomainEvent.Type.COMMENTED, incident, actor.id(), now)
				.withComment(!comment.isInternal(), actor.id()));
		return CommentDto.from(comment);
	}
}
