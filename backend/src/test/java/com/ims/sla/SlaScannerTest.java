package com.ims.sla;

import static com.ims.support.Fixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Pageable;

import com.ims.audit.AuditAction;
import com.ims.audit.AuditEntityType;
import com.ims.audit.AuditService;
import com.ims.incident.Incident;
import com.ims.incident.IncidentRepository;
import com.ims.incident.event.IncidentDomainEvent;
import com.ims.support.Fixtures;
import com.ims.user.Role;

@ExtendWith(MockitoExtension.class)
class SlaScannerTest {

	@Mock
	IncidentRepository incidents;
	@Mock
	AuditService audit;
	@Mock
	ApplicationEventPublisher events;
	@Captor
	ArgumentCaptor<Map<String, Object>> details;
	@Captor
	ArgumentCaptor<Pageable> page;

	SlaScanner scanner;

	@BeforeEach
	void setUp() {
		scanner = new SlaScanner(incidents, audit, events, Fixtures.clockAt(NOW));
	}

	private static Incident incident(long id, Instant responseDue, Instant resolutionDue) {
		Incident i = Fixtures.incident(id, Fixtures.user(10, Role.REQUESTER), 4);
		i.setAssignee(Fixtures.user(20, Role.AGENT));
		i.setDueDates(responseDue, resolutionDue);
		return i;
	}

	@Test
	void anotherInstanceHoldingTheLockMeansNothingIsReadOrChanged() {
		when(incidents.tryAdvisoryXactLock(SlaScanner.ADVISORY_LOCK_KEY)).thenReturn(false);

		assertThat(scanner.scan()).isZero();

		verify(incidents, never()).findSlaBreachCandidates(any(), any());
		verifyNoInteractions(audit, events);
	}

	@Test
	void flagsEachCandidateWithItsBreachKindAndPublishesAnEventWithoutActor() {
		Incident responseBreach = incident(1, NOW.minusSeconds(60), NOW.plusSeconds(3600));
		Incident resolutionBreach = incident(2, NOW.minusSeconds(7200), NOW.minusSeconds(60));
		when(incidents.tryAdvisoryXactLock(SlaScanner.ADVISORY_LOCK_KEY)).thenReturn(true);
		when(incidents.findSlaBreachCandidates(eq(NOW), any())).thenReturn(List.of(responseBreach, resolutionBreach));

		assertThat(scanner.scan()).isEqualTo(2);

		// per-incident mutation
		for (Incident i : List.of(responseBreach, resolutionBreach)) {
			assertThat(i.isSlaBreached()).isTrue();
			assertThat(i.getEscalationLevel()).isEqualTo(1);
			assertThat(i.getUpdatedAt()).isEqualTo(NOW);
			assertThat(i.getPriority()).isEqualTo(com.ims.incident.Priority.P3); // priority is not changed by a breach
		}
		verify(incidents).saveAndFlush(responseBreach);
		verify(incidents).saveAndFlush(resolutionBreach);

		// audit: system actor, breach kind and the missed deadline
		ArgumentCaptor<Long> ids = ArgumentCaptor.forClass(Long.class);
		verify(audit, org.mockito.Mockito.times(2)).record(isNull(), eq(AuditAction.INCIDENT_SLA_BREACHED),
				eq(AuditEntityType.INCIDENT), ids.capture(), details.capture());
		assertThat(ids.getAllValues()).containsExactly(1L, 2L);
		assertThat(details.getAllValues().get(0)).containsEntry("breach", "RESPONSE")
				.containsEntry("dueAt", NOW.minusSeconds(60).toString());
		assertThat(details.getAllValues().get(1)).containsEntry("breach", "RESOLUTION")
				.containsEntry("dueAt", NOW.minusSeconds(60).toString());

		// events: SLA_BREACHED, no actor, carrying the post-flush state
		ArgumentCaptor<Object> published = ArgumentCaptor.forClass(Object.class);
		verify(events, org.mockito.Mockito.times(2)).publishEvent(published.capture());
		assertThat(published.getAllValues()).allSatisfy(o -> {
			IncidentDomainEvent e = (IncidentDomainEvent) o;
			assertThat(e.type()).isEqualTo(IncidentDomainEvent.Type.SLA_BREACHED);
			assertThat(e.actorId()).isNull();
			assertThat(e.assigneeId()).isEqualTo(20L);
			assertThat(e.occurredAt()).isEqualTo(NOW);
		});

		// the version is bumped by the flush, so it must happen before the event snapshot is taken
		InOrder order = inOrder(incidents, events);
		order.verify(incidents).saveAndFlush(responseBreach);
		order.verify(events).publishEvent(any(IncidentDomainEvent.class));
	}

	@Test
	void usesTheInjectedClockAndTheBatchLimit() {
		when(incidents.tryAdvisoryXactLock(SlaScanner.ADVISORY_LOCK_KEY)).thenReturn(true);
		when(incidents.findSlaBreachCandidates(any(), any())).thenReturn(List.of());

		assertThat(scanner.scan()).isZero();

		verify(incidents).findSlaBreachCandidates(eq(NOW), page.capture());
		assertThat(page.getValue().getPageSize()).isEqualTo(SlaScanner.BATCH_SIZE).isEqualTo(200);
		assertThat(page.getValue().getPageNumber()).isZero();
		verifyNoInteractions(audit, events);
	}

	@Test
	void skipsACandidateThatIsNoLongerOverdueWhenReCheckedInMemory() {
		Incident notOverdue = incident(3, NOW.plusSeconds(60), NOW.plusSeconds(3600));
		when(incidents.tryAdvisoryXactLock(SlaScanner.ADVISORY_LOCK_KEY)).thenReturn(true);
		when(incidents.findSlaBreachCandidates(any(), any())).thenReturn(List.of(notOverdue));

		assertThat(scanner.scan()).isZero();

		assertThat(notOverdue.isSlaBreached()).isFalse();
		verify(incidents, never()).saveAndFlush(any());
	}
}
