package com.ims.notification;

import static com.ims.support.Fixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.ims.common.error.NotFoundException;
import com.ims.incident.Incident;
import com.ims.incident.event.IncidentDomainEvent;
import com.ims.incident.event.IncidentDomainEvent.Type;
import com.ims.notification.NotificationService.Delivery;
import com.ims.support.Fixtures;
import com.ims.user.Role;
import com.ims.user.User;
import com.ims.user.UserRepository;

@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

	@Mock
	NotificationRepository notifications;
	@Mock
	UserRepository users;

	NotificationService service;

	final User reporter = Fixtures.user(10, Role.REQUESTER);
	final User assignee = Fixtures.user(20, Role.AGENT);
	final User actor = Fixtures.user(21, Role.AGENT);

	@BeforeEach
	void setUp() {
		service = new NotificationService(notifications, users, Fixtures.clockAt(NOW));
		AtomicLong ids = new AtomicLong(100);
		lenient().when(notifications.save(any(Notification.class))).thenAnswer(inv -> {
			Notification n = inv.getArgument(0);
			ReflectionTestUtils.setField(n, "id", ids.incrementAndGet());
			return n;
		});
	}

	private Incident incident() {
		Incident i = Fixtures.incident(42, reporter, 3);
		i.setAssignee(assignee);
		return i;
	}

	@Test
	void assignedCreatesOneRowForTheAssigneeNamingTheActor() {
		when(users.findAllById(any())).thenReturn(List.of(assignee, actor));
		IncidentDomainEvent event = IncidentDomainEvent.of(Type.ASSIGNED, incident(), 21L, NOW);

		List<Delivery> deliveries = service.createFor(event);

		assertThat(deliveries).hasSize(1);
		Delivery d = deliveries.get(0);
		assertThat(d.userId()).isEqualTo(20);
		assertThat(d.notification().type()).isEqualTo(NotificationType.ASSIGNED);
		assertThat(d.notification().message()).isEqualTo("INC-42 was assigned to you by User 21");
		assertThat(d.notification().incidentId()).isEqualTo(42L);
		assertThat(d.notification().read()).isFalse();
		assertThat(d.notification().createdAt()).isEqualTo(NOW);
		verify(users, never()).findActiveIdsByRole(any()); // admins are only looked up where they are recipients
	}

	@Test
	void inactiveRecipientsAreSkipped() {
		User inactiveAssignee = Fixtures.user(20, Role.AGENT, false);
		when(users.findAllById(any())).thenReturn(List.of(inactiveAssignee, actor, reporter));
		IncidentDomainEvent event = IncidentDomainEvent.of(Type.COMMENTED, incident(), 21L, NOW).withComment(true, 21L);

		List<Delivery> deliveries = service.createFor(event);

		assertThat(deliveries).extracting(Delivery::userId).containsExactly(10L);
	}

	@Test
	void escalationReachesAssigneeAndActiveAdminsOnceEachExceptTheActor() {
		User admin = Fixtures.user(30, Role.ADMIN);
		User actingAdmin = Fixtures.user(31, Role.ADMIN);
		when(users.findActiveIdsByRole(Role.ADMIN)).thenReturn(List.of(30L, 31L));
		when(users.findAllById(any())).thenReturn(List.of(assignee, admin, actingAdmin));
		IncidentDomainEvent event = IncidentDomainEvent.of(Type.ESCALATED, incident(), 31L, NOW);

		List<Delivery> deliveries = service.createFor(event);

		assertThat(deliveries).extracting(Delivery::userId).containsExactly(20L, 30L);
		assertThat(deliveries).allSatisfy(d -> assertThat(d.notification().type()).isEqualTo(NotificationType.ESCALATED));
	}

	@Test
	void slaBreachWithoutActorNotifiesAssigneeAndAdminsWithASystemMessage() {
		User admin = Fixtures.user(30, Role.ADMIN);
		when(users.findActiveIdsByRole(Role.ADMIN)).thenReturn(List.of(30L));
		when(users.findAllById(any())).thenReturn(List.of(assignee, admin));
		IncidentDomainEvent event = IncidentDomainEvent.of(Type.SLA_BREACHED, incident(), null, NOW);

		List<Delivery> deliveries = service.createFor(event);

		assertThat(deliveries).extracting(Delivery::userId).containsExactly(20L, 30L);
		assertThat(deliveries.get(0).notification().message()).isEqualTo("INC-42 (P3) breached its SLA");
	}

	@Test
	void eventsWithoutRecipientsTouchNothing() {
		IncidentDomainEvent created = IncidentDomainEvent.of(Type.CREATED, incident(), 10L, NOW);
		IncidentDomainEvent internalNote = IncidentDomainEvent.of(Type.COMMENTED, incident(), 21L, NOW).withComment(false, 21L);
		IncidentDomainEvent selfAssigned = IncidentDomainEvent.of(Type.ASSIGNED, incident(), 20L, NOW);

		assertThat(service.createFor(created)).isEmpty();
		assertThat(service.createFor(internalNote)).isEmpty();
		assertThat(service.createFor(selfAssigned)).isEmpty();
		verifyNoInteractions(users);
		verify(notifications, never()).save(any());
	}

	@Test
	void savedRowsCarryTheEventTimeAndIncident() {
		when(users.findAllById(any())).thenReturn(List.of(reporter, actor));
		service.createFor(IncidentDomainEvent.of(Type.STATUS_CHANGED, incident(), 21L, NOW)
				.withPreviousStatus(com.ims.incident.Status.OPEN));

		ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class);
		verify(notifications).save(saved.capture());
		assertThat(saved.getValue().getUserId()).isEqualTo(10L);
		assertThat(saved.getValue().getIncidentId()).isEqualTo(42L);
		assertThat(saved.getValue().getCreatedAt()).isEqualTo(NOW);
		assertThat(saved.getValue().getReadAt()).isNull();
	}

	@Test
	void markReadOfAnotherUsersNotificationIsNotFound() {
		when(notifications.findByIdAndUserId(5L, 99L)).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.markRead(5L, 99L)).isInstanceOf(NotFoundException.class);
	}

	@Test
	void markReadKeepsTheFirstReadTime() {
		Notification n = new Notification(10, NotificationType.ASSIGNED, "m", 1L, NOW.minusSeconds(60));
		when(notifications.findByIdAndUserId(5L, 10L)).thenReturn(Optional.of(n));

		service.markRead(5L, 10L);
		assertThat(n.getReadAt()).isEqualTo(NOW);
		n.markRead(NOW.plusSeconds(5));
		assertThat(n.getReadAt()).isEqualTo(NOW);
	}
}
