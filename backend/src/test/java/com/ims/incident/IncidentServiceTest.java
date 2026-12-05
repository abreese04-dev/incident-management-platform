package com.ims.incident;

import static com.ims.support.Fixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import com.ims.audit.AuditAction;
import com.ims.audit.AuditEntityType;
import com.ims.audit.AuditService;
import com.ims.auth.CurrentUser;
import com.ims.common.error.BusinessRuleException;
import com.ims.common.error.ConflictException;
import com.ims.common.error.ForbiddenException;
import com.ims.common.error.NotFoundException;
import com.ims.common.error.ValidationFailedException;
import com.ims.incident.IncidentDtos.AssignRequest;
import com.ims.incident.IncidentDtos.CreateIncidentRequest;
import com.ims.incident.IncidentDtos.EscalateRequest;
import com.ims.incident.IncidentDtos.IncidentDto;
import com.ims.incident.IncidentDtos.TransitionRequest;
import com.ims.incident.IncidentDtos.UpdateIncidentRequest;
import com.ims.incident.event.IncidentDomainEvent;
import com.ims.sla.SlaCalculator;
import com.ims.sla.SlaPolicyDto;
import com.ims.sla.SlaPolicyService;
import com.ims.support.Fixtures;
import com.ims.user.Role;
import com.ims.user.User;
import com.ims.user.UserRepository;

@ExtendWith(MockitoExtension.class)
class IncidentServiceTest {

	private static final long INCIDENT_ID = 42L;
	private static final long VERSION = 3L;

	@Mock
	IncidentRepository incidents;
	@Mock
	UserRepository users;
	@Mock
	SlaPolicyService policies;
	@Mock
	AuditService audit;
	@Mock
	ApplicationEventPublisher events;
	@Captor
	ArgumentCaptor<Map<String, Object>> details;
	@Captor
	ArgumentCaptor<Object> published;

	IncidentService service;

	final User reporter = Fixtures.user(10, Role.REQUESTER);
	final User agent = Fixtures.user(20, Role.AGENT);
	final CurrentUser staff = new CurrentUser(20, Role.AGENT);
	final CurrentUser reporterActor = new CurrentUser(10, Role.REQUESTER);
	Incident incident;

	@BeforeEach
	void setUp() {
		SlaCalculator sla = new SlaCalculator(Fixtures.clockAt(NOW));
		service = new IncidentService(incidents, users, policies, sla, audit, events, new IncidentMapper(sla),
				Fixtures.clockAt(NOW));
		lenient().when(policies.findAll()).thenReturn(List.of(
				new SlaPolicyDto(Priority.P1, 15, 240),
				new SlaPolicyDto(Priority.P2, 60, 480),
				new SlaPolicyDto(Priority.P3, 240, 1440),
				new SlaPolicyDto(Priority.P4, 480, 4320)));
		// stands in for the database: assigns an identity to new rows
		lenient().when(incidents.saveAndFlush(any(Incident.class))).thenAnswer(inv -> {
			Incident saved = inv.getArgument(0);
			if (saved.getId() == null) {
				org.springframework.test.util.ReflectionTestUtils.setField(saved, "id", 99L);
			}
			return saved;
		});
		incident = Fixtures.incident(INCIDENT_ID, reporter, VERSION);
		lenient().when(incidents.findWithPeopleById(INCIDENT_ID)).thenReturn(Optional.of(incident));
	}

	private IncidentDomainEvent publishedEvent() {
		verify(events).publishEvent(published.capture());
		return (IncidentDomainEvent) published.getValue();
	}

	@Nested
	class Create {

		@Test
		void derivesDueDatesFromThePolicyOfTheChosenPriority() {
			when(users.findById(10L)).thenReturn(Optional.of(reporter));

			IncidentDto dto = service.create(
					new CreateIncidentRequest("  VPN down  ", "Cannot connect", Priority.P1, Category.NETWORK), reporterActor);

			assertThat(dto.status()).isEqualTo(Status.OPEN);
			assertThat(dto.title()).isEqualTo("VPN down");
			assertThat(dto.responseDueAt()).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
			assertThat(dto.resolutionDueAt()).isEqualTo(NOW.plus(Duration.ofMinutes(240)));
			assertThat(dto.reporter().id()).isEqualTo(10L);
			assertThat(dto.assignee()).isNull();
		}

		@Test
		void writesAuditAndPublishesCreatedEvent() {
			when(users.findById(10L)).thenReturn(Optional.of(reporter));

			service.create(new CreateIncidentRequest("Title", "Body", Priority.P3, Category.SOFTWARE), reporterActor);

			verify(audit).record(eq(10L), eq(AuditAction.INCIDENT_CREATED), eq(AuditEntityType.INCIDENT), eq(99L),
					details.capture());
			assertThat(details.getValue()).containsEntry("priority", "P3").containsEntry("category", "SOFTWARE");
			IncidentDomainEvent event = publishedEvent();
			assertThat(event.type()).isEqualTo(IncidentDomainEvent.Type.CREATED);
			assertThat(event.incidentId()).isEqualTo(99L);
			assertThat(event.reporterId()).isEqualTo(10L);
			assertThat(event.actorId()).isEqualTo(10L);
			assertThat(event.occurredAt()).isEqualTo(NOW);
		}
	}

	@Nested
	class Visibility {

		@Test
		void requesterCannotSeeSomeoneElsesIncidentAndGetsNotFound() {
			CurrentUser stranger = new CurrentUser(11, Role.REQUESTER);
			assertThatThrownBy(() -> service.get(INCIDENT_ID, stranger)).isInstanceOf(NotFoundException.class);
		}

		@Test
		void requesterCanSeeTheirOwnIncident() {
			assertThat(service.get(INCIDENT_ID, reporterActor).key()).isEqualTo("INC-42");
		}

		@Test
		void staffCanSeeAnyIncident() {
			assertThat(service.get(INCIDENT_ID, staff).id()).isEqualTo(INCIDENT_ID);
		}

		@Test
		void missingIncidentIsNotFound() {
			assertThatThrownBy(() -> service.get(404L, staff)).isInstanceOf(NotFoundException.class);
		}
	}

	@Nested
	class Assign {

		@Test
		void assignsAnActiveAgentAndRecordsPreviousAssignee() {
			when(users.findById(20L)).thenReturn(Optional.of(agent));

			IncidentDto dto = service.assign(INCIDENT_ID, new AssignRequest(VERSION, 20L), staff);

			assertThat(dto.assignee().id()).isEqualTo(20L);
			verify(audit).record(eq(20L), eq(AuditAction.INCIDENT_ASSIGNED), eq(AuditEntityType.INCIDENT), eq(INCIDENT_ID),
					details.capture());
			assertThat(details.getValue()).containsEntry("from", null).containsEntry("to", 20L);
			IncidentDomainEvent event = publishedEvent();
			assertThat(event.type()).isEqualTo(IncidentDomainEvent.Type.ASSIGNED);
			assertThat(event.assigneeId()).isEqualTo(20L);
			assertThat(event.previousAssigneeId()).isNull();
		}

		@Test
		void rejectsARequesterAsAssignee() {
			when(users.findById(10L)).thenReturn(Optional.of(reporter));
			assertThatThrownBy(() -> service.assign(INCIDENT_ID, new AssignRequest(VERSION, 10L), staff))
					.isInstanceOf(BusinessRuleException.class);
			verifyNoInteractions(audit, events);
			assertThat(incident.getAssignee()).isNull();
		}

		@Test
		void rejectsAnInactiveAgent() {
			when(users.findById(21L)).thenReturn(Optional.of(Fixtures.user(21, Role.AGENT, false)));
			assertThatThrownBy(() -> service.assign(INCIDENT_ID, new AssignRequest(VERSION, 21L), staff))
					.isInstanceOf(BusinessRuleException.class);
			verifyNoInteractions(audit, events);
		}

		@Test
		void rejectsAnUnknownAssignee() {
			when(users.findById(999L)).thenReturn(Optional.empty());
			assertThatThrownBy(() -> service.assign(INCIDENT_ID, new AssignRequest(VERSION, 999L), staff))
					.isInstanceOf(BusinessRuleException.class);
		}

		@Test
		void acceptsAnActiveAdmin() {
			User admin = Fixtures.user(30, Role.ADMIN);
			when(users.findById(30L)).thenReturn(Optional.of(admin));
			assertThat(service.assign(INCIDENT_ID, new AssignRequest(VERSION, 30L), staff).assignee().id()).isEqualTo(30L);
		}

		@Test
		void nullUnassignsAndKeepsThePreviousAssigneeInTheEvent() {
			incident.setAssignee(agent);

			IncidentDto dto = service.assign(INCIDENT_ID, new AssignRequest(VERSION, null), staff);

			assertThat(dto.assignee()).isNull();
			IncidentDomainEvent event = publishedEvent();
			assertThat(event.previousAssigneeId()).isEqualTo(20L);
			assertThat(event.assigneeId()).isNull();
		}

		@Test
		void assigningTheCurrentAssigneeAgainIsANoOp() {
			incident.setAssignee(agent);
			when(users.findById(20L)).thenReturn(Optional.of(agent));

			service.assign(INCIDENT_ID, new AssignRequest(VERSION, 20L), staff);

			verifyNoInteractions(audit, events);
			verify(incidents, never()).saveAndFlush(any(Incident.class));
		}

		@Test
		void staleVersionIsRejectedBeforeAnythingChanges() {
			assertThatThrownBy(() -> service.assign(INCIDENT_ID, new AssignRequest(VERSION - 1, 20L), staff))
					.isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.getCode()).isEqualTo("STALE_VERSION"));
			verifyNoInteractions(audit, events);
		}
	}

	@Nested
	class Escalate {

		@Test
		void bumpsPriorityOneLevelIncrementsLevelAndRecalculatesDueDatesFromCreatedAt() {
			IncidentDto dto = service.escalate(INCIDENT_ID, new EscalateRequest(VERSION, " Customer impact "), staff);

			assertThat(dto.priority()).isEqualTo(Priority.P2);
			assertThat(dto.escalationLevel()).isEqualTo(1);
			assertThat(dto.responseDueAt()).isEqualTo(incident.getCreatedAt().plus(Duration.ofMinutes(60)));
			assertThat(dto.resolutionDueAt()).isEqualTo(incident.getCreatedAt().plus(Duration.ofMinutes(480)));
			verify(audit).record(eq(20L), eq(AuditAction.INCIDENT_ESCALATED), eq(AuditEntityType.INCIDENT), eq(INCIDENT_ID),
					details.capture());
			assertThat(details.getValue()).containsEntry("reason", "Customer impact").containsEntry("level", 1)
					.containsEntry("priority", List.of("P3", "P2"));
			assertThat(publishedEvent().type()).isEqualTo(IncidentDomainEvent.Type.ESCALATED);
		}

		@Test
		void p1StaysP1ButTheEscalationLevelStillGoesUp() {
			// already escalated twice: P3 -> P2 -> P1
			incident.setPriority(Priority.P1);
			incident.incrementEscalationLevel();
			incident.incrementEscalationLevel();

			IncidentDto dto = service.escalate(INCIDENT_ID, new EscalateRequest(VERSION, "again"), staff);

			assertThat(dto.priority()).isEqualTo(Priority.P1);
			assertThat(dto.escalationLevel()).isEqualTo(3);
			assertThat(dto.resolutionDueAt()).isEqualTo(incident.getCreatedAt().plus(Duration.ofMinutes(240)));
		}

		@Test
		void priorityEscalationOrderIsP4P3P2P1() {
			assertThat(Priority.P4.escalated()).isEqualTo(Priority.P3);
			assertThat(Priority.P3.escalated()).isEqualTo(Priority.P2);
			assertThat(Priority.P2.escalated()).isEqualTo(Priority.P1);
			assertThat(Priority.P1.escalated()).isEqualTo(Priority.P1);
		}

		@Test
		void staleVersionIsRejected() {
			assertThatThrownBy(() -> service.escalate(INCIDENT_ID, new EscalateRequest(VERSION + 5, "r"), staff))
					.isInstanceOf(ConflictException.class);
			assertThat(incident.getEscalationLevel()).isZero();
		}

		@Test
		void resolvedAndClosedIncidentsCannotBeEscalated() {
			for (Status done : List.of(Status.RESOLVED, Status.CLOSED)) {
				incident.setStatus(done);
				assertThatThrownBy(() -> service.escalate(INCIDENT_ID, new EscalateRequest(VERSION, "too late"), staff))
						.isInstanceOf(BusinessRuleException.class);
			}
			assertThat(incident.getPriority()).isEqualTo(Priority.P3);
			assertThat(incident.getEscalationLevel()).isZero();
			verifyNoInteractions(audit, events);
		}
	}

	@Nested
	class Update {

		@Test
		void priorityChangeRecalculatesDueDatesFromTheOriginalCreatedAt() {
			IncidentDto dto = service.update(INCIDENT_ID,
					new UpdateIncidentRequest(VERSION, null, null, Priority.P1, null), staff);

			assertThat(dto.priority()).isEqualTo(Priority.P1);
			assertThat(dto.resolutionDueAt()).isEqualTo(incident.getCreatedAt().plus(Duration.ofMinutes(240)));
			assertThat(dto.responseDueAt()).isEqualTo(incident.getCreatedAt().plus(Duration.ofMinutes(15)));
			verify(audit).record(eq(20L), eq(AuditAction.INCIDENT_UPDATED), eq(AuditEntityType.INCIDENT), eq(INCIDENT_ID),
					details.capture());
			assertThat(details.getValue().get("changes")).isEqualTo(Map.of("priority", List.of("P3", "P1")));
		}

		@Test
		void priorityOfAResolvedOrClosedIncidentCannotBeChangedButTheTextCan() {
			for (Status done : List.of(Status.RESOLVED, Status.CLOSED)) {
				incident.setStatus(done);
				assertThatThrownBy(() -> service.update(INCIDENT_ID,
						new UpdateIncidentRequest(VERSION, null, null, Priority.P4, null), staff))
						.isInstanceOf(BusinessRuleException.class);
				assertThat(incident.getPriority()).isEqualTo(Priority.P3);
			}
			verifyNoInteractions(audit, events);

			// title, description and category stay editable, and echoing the current priority is not a change
			IncidentDto dto = service.update(INCIDENT_ID,
					new UpdateIncidentRequest(VERSION, "Better title", null, Priority.P3, Category.NETWORK), staff);
			assertThat(dto.title()).isEqualTo("Better title");
			assertThat(dto.priority()).isEqualTo(Priority.P3);
		}

		@Test
		void nothingChangedMeansNoWriteNoAuditNoEvent() {
			service.update(INCIDENT_ID, new UpdateIncidentRequest(VERSION, "Printer on fire", null, Priority.P3, null), staff);
			verifyNoInteractions(audit, events);
			verify(incidents, never()).saveAndFlush(any(Incident.class));
		}

		@Test
		void staleVersionIsRejected() {
			assertThatThrownBy(() -> service.update(INCIDENT_ID,
					new UpdateIncidentRequest(0L, "New title", null, null, null), staff))
					.isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.getCode()).isEqualTo("STALE_VERSION"));
			assertThat(incident.getTitle()).isEqualTo("Printer on fire");
		}
	}

	@Nested
	class Transition {

		private IncidentDto move(Status target, String note, CurrentUser actor) {
			return service.transition(INCIDENT_ID, new TransitionRequest(VERSION, target, note), actor);
		}

		@Test
		void resolvingRequiresANonBlankResolutionNote() {
			incident.setStatus(Status.IN_PROGRESS);
			assertThatThrownBy(() -> move(Status.RESOLVED, null, staff))
					.isInstanceOfSatisfying(ValidationFailedException.class, e -> {
						assertThat(e.getCode()).isEqualTo("VALIDATION_FAILED");
						assertThat(e.getErrors()).extracting("field").containsExactly("resolutionNote");
					});
			assertThatThrownBy(() -> move(Status.RESOLVED, "   ", staff)).isInstanceOf(ValidationFailedException.class);
			assertThat(incident.getStatus()).isEqualTo(Status.IN_PROGRESS);
			assertThat(incident.getResolvedAt()).isNull();
			verifyNoInteractions(audit, events);
		}

		@Test
		void resolvingStoresTheTrimmedNoteAndTimestamp() {
			incident.setStatus(Status.IN_PROGRESS);
			IncidentDto dto = move(Status.RESOLVED, "  Replaced the toner  ", staff);
			assertThat(dto.status()).isEqualTo(Status.RESOLVED);
			assertThat(dto.resolvedAt()).isEqualTo(NOW);
			assertThat(dto.resolutionNote()).isEqualTo("Replaced the toner");
		}

		@Test
		void reporterCanConfirmTheirOwnResolvedIncident() {
			incident.setStatus(Status.RESOLVED);
			incident.setResolved(NOW.minusSeconds(60), "fixed");

			IncidentDto dto = move(Status.CLOSED, null, reporterActor);

			assertThat(dto.status()).isEqualTo(Status.CLOSED);
			assertThat(dto.closedAt()).isEqualTo(NOW);
			assertThat(dto.resolvedAt()).isEqualTo(NOW.minusSeconds(60));
		}

		@Test
		void reporterCanReopenAndReopeningClearsResolvedAtAndNote() {
			incident.setStatus(Status.RESOLVED);
			incident.setResolved(NOW.minusSeconds(60), "fixed");

			IncidentDto dto = move(Status.IN_PROGRESS, null, reporterActor);

			assertThat(dto.status()).isEqualTo(Status.IN_PROGRESS);
			assertThat(dto.resolvedAt()).isNull();
			assertThat(dto.resolutionNote()).isNull();
			IncidentDomainEvent event = publishedEvent();
			assertThat(event.previousStatus()).isEqualTo(Status.RESOLVED);
			assertThat(event.status()).isEqualTo(Status.IN_PROGRESS);
		}

		@Test
		void reporterCannotMakeAnyOtherMove() {
			// OPEN -> CLOSED (cancel) is staff only
			assertThatThrownBy(() -> move(Status.CLOSED, null, reporterActor)).isInstanceOf(ForbiddenException.class);
			assertThatThrownBy(() -> move(Status.IN_PROGRESS, null, reporterActor)).isInstanceOf(ForbiddenException.class);
			assertThat(incident.getStatus()).isEqualTo(Status.OPEN);
		}

		@Test
		void aRequesterWhoIsNotTheReporterGetsNotFoundNotForbidden() {
			assertThatThrownBy(() -> move(Status.CLOSED, null, new CurrentUser(77, Role.REQUESTER)))
					.isInstanceOf(NotFoundException.class);
		}

		@Test
		void staffCanCancelAnOpenIncident() {
			IncidentDto dto = move(Status.CLOSED, null, staff);
			assertThat(dto.status()).isEqualTo(Status.CLOSED);
			assertThat(dto.closedAt()).isEqualTo(NOW);
			assertThat(dto.resolvedAt()).isNull();
		}

		@Test
		void invalidTransitionIsAConflictWithItsOwnCode() {
			assertThatThrownBy(() -> move(Status.RESOLVED, "note", staff))
					.isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.getCode()).isEqualTo("INVALID_TRANSITION"));
			incident.setStatus(Status.CLOSED);
			assertThatThrownBy(() -> move(Status.IN_PROGRESS, null, staff))
					.isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.getCode()).isEqualTo("INVALID_TRANSITION"));
		}

		@Test
		void staleVersionIsRejected() {
			assertThatThrownBy(() -> service.transition(INCIDENT_ID,
					new TransitionRequest(VERSION + 1, Status.IN_PROGRESS, null), staff))
					.isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.getCode()).isEqualTo("STALE_VERSION"));
			assertThat(incident.getStatus()).isEqualTo(Status.OPEN);
		}

		@Test
		void firstMoveToInProgressByNonReporterStaffSetsFirstResponse() {
			IncidentDto dto = move(Status.IN_PROGRESS, null, staff);
			assertThat(dto.firstResponseAt()).isEqualTo(NOW);
		}

		@Test
		void firstResponseIsNotOverwrittenByLaterMoves() {
			Instant earlier = NOW.minusSeconds(600);
			incident.setFirstResponseAt(earlier);
			assertThat(move(Status.IN_PROGRESS, null, staff).firstResponseAt()).isEqualTo(earlier);
		}

		@Test
		void aStaffReporterPickingUpTheirOwnIncidentIsNotAFirstResponse() {
			User staffReporter = Fixtures.user(20, Role.AGENT);
			incident = Fixtures.incident(INCIDENT_ID, staffReporter, VERSION);
			when(incidents.findWithPeopleById(INCIDENT_ID)).thenReturn(Optional.of(incident));

			assertThat(move(Status.IN_PROGRESS, null, staff).firstResponseAt()).isNull();
		}

		@Test
		void writesAuditWithFromAndTo() {
			move(Status.IN_PROGRESS, null, staff);
			verify(audit).record(eq(20L), eq(AuditAction.INCIDENT_STATUS_CHANGED), eq(AuditEntityType.INCIDENT),
					eq(INCIDENT_ID), details.capture());
			assertThat(details.getValue()).containsEntry("from", "OPEN").containsEntry("to", "IN_PROGRESS");
		}
	}
}
