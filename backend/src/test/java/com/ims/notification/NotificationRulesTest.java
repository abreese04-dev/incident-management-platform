package com.ims.notification;

import static com.ims.support.Fixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.ims.incident.Incident;
import com.ims.incident.Priority;
import com.ims.incident.Status;
import com.ims.incident.event.IncidentDomainEvent;
import com.ims.incident.event.IncidentDomainEvent.Type;
import com.ims.support.Fixtures;
import com.ims.user.Role;

class NotificationRulesTest {

	private static final long REPORTER = 10;
	private static final long ASSIGNEE = 20;
	private static final long OTHER_AGENT = 21;
	private static final long ADMIN_1 = 30;
	private static final long ADMIN_2 = 31;
	private static final List<Long> ADMINS = List.of(ADMIN_1, ADMIN_2);

	/** An incident reported by 10 and assigned to 20 (unless {@code assigned} is false). */
	private static IncidentDomainEvent event(Type type, Long actorId, boolean assigned) {
		Incident incident = Fixtures.incident(42, Fixtures.user(REPORTER, Role.REQUESTER), 3);
		if (assigned) {
			incident.setAssignee(Fixtures.user(ASSIGNEE, Role.AGENT));
		}
		return IncidentDomainEvent.of(type, incident, actorId, NOW);
	}

	@Nested
	class Assigned {

		@Test
		void notifiesTheNewAssigneeOnly() {
			assertThat(NotificationRules.candidateRecipients(event(Type.ASSIGNED, OTHER_AGENT, true), ADMINS))
					.containsExactly(ASSIGNEE);
		}

		@Test
		void selfAssignmentNotifiesNobody() {
			assertThat(NotificationRules.candidateRecipients(event(Type.ASSIGNED, ASSIGNEE, true), ADMINS)).isEmpty();
		}

		@Test
		void unassignmentNotifiesNobody() {
			assertThat(NotificationRules.candidateRecipients(event(Type.ASSIGNED, OTHER_AGENT, false), ADMINS)).isEmpty();
		}
	}

	@Nested
	class StatusChanged {

		@Test
		void notifiesTheReporter() {
			assertThat(NotificationRules.candidateRecipients(event(Type.STATUS_CHANGED, ASSIGNEE, true), ADMINS))
					.containsExactly(REPORTER);
		}

		@Test
		void doesNotNotifyTheReporterAboutTheirOwnChange() {
			assertThat(NotificationRules.candidateRecipients(event(Type.STATUS_CHANGED, REPORTER, true), ADMINS)).isEmpty();
		}
	}

	@Nested
	class Commented {

		@Test
		void publicCommentNotifiesReporterAndAssignee() {
			IncidentDomainEvent e = event(Type.COMMENTED, OTHER_AGENT, true).withComment(true, OTHER_AGENT);
			assertThat(NotificationRules.candidateRecipients(e, ADMINS)).containsExactly(REPORTER, ASSIGNEE);
			assertThat(NotificationRules.typeOf(e)).contains(NotificationType.COMMENT_ADDED);
		}

		@Test
		void authorIsNeverNotified() {
			assertThat(NotificationRules.candidateRecipients(
					event(Type.COMMENTED, ASSIGNEE, true).withComment(true, ASSIGNEE), ADMINS)).containsExactly(REPORTER);
			assertThat(NotificationRules.candidateRecipients(
					event(Type.COMMENTED, REPORTER, true).withComment(true, REPORTER), ADMINS)).containsExactly(ASSIGNEE);
		}

		@Test
		void unassignedIncidentOnlyNotifiesTheReporter() {
			assertThat(NotificationRules.candidateRecipients(
					event(Type.COMMENTED, OTHER_AGENT, false).withComment(true, OTHER_AGENT), ADMINS)).containsExactly(REPORTER);
		}

		@Test
		void internalNoteNotifiesNobodyAndHasNoType() {
			IncidentDomainEvent e = event(Type.COMMENTED, OTHER_AGENT, true).withComment(false, OTHER_AGENT);
			assertThat(NotificationRules.candidateRecipients(e, ADMINS)).isEmpty();
			assertThat(NotificationRules.typeOf(e)).isEmpty();
		}
	}

	@Nested
	class EscalatedAndBreached {

		@Test
		void escalationNotifiesAssigneeAndAllAdminsExceptTheActor() {
			assertThat(NotificationRules.candidateRecipients(event(Type.ESCALATED, ADMIN_1, true), ADMINS))
					.containsExactly(ASSIGNEE, ADMIN_2);
		}

		@Test
		void recipientsAreDeduplicatedWhenTheAssigneeIsAlsoAnAdmin() {
			Incident incident = Fixtures.incident(42, Fixtures.user(REPORTER, Role.REQUESTER), 3);
			incident.setAssignee(Fixtures.user(ADMIN_2, Role.ADMIN));
			IncidentDomainEvent e = IncidentDomainEvent.of(Type.ESCALATED, incident, OTHER_AGENT, NOW);
			assertThat(NotificationRules.candidateRecipients(e, ADMINS)).containsExactly(ADMIN_2, ADMIN_1);
		}

		@Test
		void slaBreachHasNoActorSoNobodyIsExcluded() {
			IncidentDomainEvent e = event(Type.SLA_BREACHED, null, true);
			assertThat(NotificationRules.candidateRecipients(e, ADMINS)).containsExactly(ASSIGNEE, ADMIN_1, ADMIN_2);
			assertThat(NotificationRules.typeOf(e)).contains(NotificationType.SLA_BREACHED);
		}

		@Test
		void unassignedBreachNotifiesAdminsOnly() {
			assertThat(NotificationRules.candidateRecipients(event(Type.SLA_BREACHED, null, false), ADMINS))
					.containsExactly(ADMIN_1, ADMIN_2);
		}

		@Test
		void onlyTheseTypesLookUpAdmins() {
			for (Type type : Type.values()) {
				assertThat(NotificationRules.notifiesAdmins(type)).isEqualTo(type == Type.ESCALATED || type == Type.SLA_BREACHED);
			}
		}
	}

	@Test
	void createdAndUpdatedNotifyNobody() {
		for (Type type : List.of(Type.CREATED, Type.UPDATED)) {
			IncidentDomainEvent e = event(type, REPORTER, true);
			assertThat(NotificationRules.candidateRecipients(e, ADMINS)).isEmpty();
			assertThat(NotificationRules.typeOf(e)).isEmpty();
		}
	}

	@Test
	void typesMapOneToOne() {
		assertThat(NotificationRules.typeOf(event(Type.ASSIGNED, 1L, true))).contains(NotificationType.ASSIGNED);
		assertThat(NotificationRules.typeOf(event(Type.STATUS_CHANGED, 1L, true))).contains(NotificationType.STATUS_CHANGED);
		assertThat(NotificationRules.typeOf(event(Type.ESCALATED, 1L, true))).contains(NotificationType.ESCALATED);
	}

	@Test
	void messagesAreHumanReadable() {
		assertThat(NotificationRules.message(event(Type.ASSIGNED, OTHER_AGENT, true), "Alex Rivera"))
				.isEqualTo("INC-42 was assigned to you by Alex Rivera");

		IncidentDomainEvent moved = event(Type.STATUS_CHANGED, OTHER_AGENT, true).withPreviousStatus(Status.OPEN);
		assertThat(NotificationRules.message(moved, "Alex Rivera")).isEqualTo("INC-42 was moved to open by Alex Rivera");

		IncidentDomainEvent commented = event(Type.COMMENTED, OTHER_AGENT, true).withComment(true, OTHER_AGENT);
		assertThat(NotificationRules.message(commented, "Alex Rivera")).isEqualTo("Alex Rivera commented on INC-42");

		assertThat(NotificationRules.message(event(Type.ESCALATED, OTHER_AGENT, true), "Alex Rivera"))
				.isEqualTo("INC-42 was escalated to " + Priority.P3 + " by Alex Rivera");

		assertThat(NotificationRules.message(event(Type.SLA_BREACHED, null, true), null))
				.isEqualTo("INC-42 (P3) breached its SLA");
	}
}
