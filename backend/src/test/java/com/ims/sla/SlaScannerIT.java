package com.ims.sla;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;

import io.micrometer.core.instrument.MeterRegistry;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.ims.incident.Category;
import com.ims.incident.Priority;
import com.ims.support.AbstractIntegrationTest;
import com.ims.user.Role;

import tools.jackson.databind.JsonNode;

class SlaScannerIT extends AbstractIntegrationTest {

	@Autowired
	SlaScanner scanner;
	@Autowired
	MeterRegistry meters;
	@Autowired
	DataSource dataSource;

	/** Moves the deadlines relative to the real clock, which is what the scanner's Clock reads. */
	private void setDeadlines(long incidentId, String responseDueOffset, String resolutionDueOffset) {
		jdbc.update("update incidents set response_due_at = now() + ?::interval, resolution_due_at = now() + ?::interval where id = ?",
				responseDueOffset, resolutionDueOffset, incidentId);
	}

	private Map<String, Object> row(long id) {
		return jdbc.queryForMap("select sla_breached, escalation_level, version, priority, status from incidents where id = ?", id);
	}

	private double breaches(Priority p) {
		return meters.get("ims.sla.breaches").tag("priority", p.name()).counter().count();
	}

	private List<Map<String, Object>> breachAudit(long incidentId) {
		return jdbc.queryForList("select actor_id, details::text as details from audit_events "
				+ "where action = 'INCIDENT_SLA_BREACHED' and entity_type = 'INCIDENT' and entity_id = ?", incidentId);
	}

	private int notificationsOfType(long userId, String type) {
		return jdbc.queryForObject("select count(*) from notifications where user_id = ? and type = ?", Integer.class, userId, type);
	}

	@Test
	void resolutionBreachIsFlaggedEscalatedAuditedAndNotified() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		Actor assignee = newActor(Role.AGENT);
		Actor admin = newActor(Role.ADMIN);
		long inactiveAdmin = insertUser("inactive-admin-" + uid() + "@test.dev", Role.ADMIN, false);
		JsonNode incident = assign(agent, createIncident(requester, "Overdue " + uid(), Priority.P3, Category.SOFTWARE), assignee);
		long id = incident.get("id").asLong();
		long versionBefore = incident.get("version").asLong();
		setDeadlines(id, "-2 hours", "-1 hour");
		double metricBefore = breaches(Priority.P3);

		int flagged = scanner.scan();

		assertThat(flagged).isGreaterThanOrEqualTo(1);
		Map<String, Object> row = row(id);
		assertThat(row.get("sla_breached")).isEqualTo(true);
		assertThat(((Number) row.get("escalation_level")).intValue()).isEqualTo(1);
		assertThat(((Number) row.get("version")).longValue()).isGreaterThan(versionBefore);
		assertThat(row.get("priority")).isEqualTo("P3"); // the breach flags, it does not change the priority
		assertThat(row.get("status")).isEqualTo("OPEN");

		List<Map<String, Object>> audit = breachAudit(id);
		assertThat(audit).hasSize(1);
		assertThat(audit.get(0).get("actor_id")).isNull();
		JsonNode details = json.readTree((String) audit.get(0).get("details"));
		assertThat(details.get("breach").asString()).isEqualTo("RESOLUTION");
		assertThat(details.get("dueAt").asString()).isNotBlank();

		// assignee and admins are told; the reporter, the assigning agent and deactivated admins are not
		assertThat(notificationsOfType(assignee.id(), "SLA_BREACHED")).isEqualTo(1);
		assertThat(notificationsOfType(admin.id(), "SLA_BREACHED")).isEqualTo(1);
		assertThat(notificationsOfType(requester.id(), "SLA_BREACHED")).isZero();
		assertThat(notificationsOfType(agent.id(), "SLA_BREACHED")).isZero();
		assertThat(notificationsOfType(inactiveAdmin, "SLA_BREACHED")).isZero();
		String message = jdbc.queryForObject("select message from notifications where user_id = ? and type = 'SLA_BREACHED'",
				String.class, assignee.id());
		assertThat(message).isEqualTo(incident.get("key").asString() + " (P3) breached its SLA");

		assertThat(breaches(Priority.P3)).isEqualTo(metricBefore + 1);

		// the REST view agrees
		JsonNode dto = getIncident(agent, id);
		assertThat(dto.get("slaBreached").asBoolean()).isTrue();
		assertThat(dto.get("slaState").asString()).isEqualTo("BREACHED");
		assertThat(dto.get("escalationLevel").asInt()).isEqualTo(1);
	}

	@Test
	void anIncidentIsFlaggedOnlyOnce() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		long id = createIncident(requester).get("id").asLong();
		setDeadlines(id, "-2 hours", "-1 hour");

		scanner.scan();
		long versionAfterFirst = ((Number) row(id).get("version")).longValue();
		scanner.scan();

		assertThat(breachAudit(id)).hasSize(1);
		assertThat(((Number) row(id).get("escalation_level")).intValue()).isEqualTo(1);
		assertThat(((Number) row(id).get("version")).longValue()).isEqualTo(versionAfterFirst);
	}

	@Test
	void unansweredIncidentPastItsResponseDeadlineIsAResponseBreach() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		long id = createIncident(requester, "Silent " + uid(), Priority.P1, Category.SECURITY).get("id").asLong();
		setDeadlines(id, "-10 minutes", "+3 hours");
		double metricBefore = breaches(Priority.P1);

		scanner.scan();

		assertThat(row(id).get("sla_breached")).isEqualTo(true);
		JsonNode details = json.readTree((String) breachAudit(id).get(0).get("details"));
		assertThat(details.get("breach").asString()).isEqualTo("RESPONSE");
		assertThat(breaches(Priority.P1)).isEqualTo(metricBefore + 1);
	}

	@Test
	void incidentsThatAreAnsweredResolvedClosedOrNotYetDueAreLeftAlone() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);

		// not yet due
		long fresh = createIncident(requester).get("id").asLong();
		// response overdue, but a first response exists and resolution is still ahead
		JsonNode answeredIncident = createIncident(requester);
		long answered = answeredIncident.get("id").asLong();
		post(agent, "/api/incidents/" + answered + "/comments", Map.of("body", "looking", "internal", false))
				.andExpect(status().isCreated());
		setDeadlines(answered, "-1 hour", "+2 hours");
		// resolved after its deadline passed
		JsonNode toResolve = createIncident(requester);
		long resolved = toResolve.get("id").asLong();
		JsonNode inProgress = transition(agent, toResolve, "IN_PROGRESS", null);
		transition(agent, inProgress, "RESOLVED", "fixed");
		setDeadlines(resolved, "-3 hours", "-2 hours");

		scanner.scan();

		for (long id : new long[] { fresh, answered, resolved }) {
			assertThat(row(id).get("sla_breached")).as("incident " + id).isEqualTo(false);
			assertThat(breachAudit(id)).isEmpty();
		}
	}

	@Test
	void onHoldIncidentsStillBreach() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		JsonNode created = createIncident(requester);
		long id = created.get("id").asLong();
		JsonNode inProgress = transition(agent, created, "IN_PROGRESS", null);
		transition(agent, inProgress, "ON_HOLD", null);
		setDeadlines(id, "-2 hours", "-1 hour");

		scanner.scan();

		assertThat(row(id).get("sla_breached")).isEqualTo(true);
	}

	@Test
	void whileAnotherSessionHoldsTheAdvisoryLockTheScanDoesNothing() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		long id = createIncident(requester).get("id").asLong();
		setDeadlines(id, "-2 hours", "-1 hour");

		try (Connection other = dataSource.getConnection()) {
			// a session-level lock on a different connection = "another instance is scanning"
			try (PreparedStatement lock = other.prepareStatement("select pg_advisory_lock(?)")) {
				lock.setLong(1, SlaScanner.ADVISORY_LOCK_KEY);
				lock.execute();
			}
			try {
				assertThat(scanner.scan()).isZero();
				assertThat(row(id).get("sla_breached")).isEqualTo(false);
				assertThat(breachAudit(id)).isEmpty();
			}
			finally {
				try (PreparedStatement unlock = other.prepareStatement("select pg_advisory_unlock(?)")) {
					unlock.setLong(1, SlaScanner.ADVISORY_LOCK_KEY);
					unlock.execute();
				}
			}
		}

		// lock released: the next tick does the work
		assertThat(scanner.scan()).isGreaterThanOrEqualTo(1);
		assertThat(row(id).get("sla_breached")).isEqualTo(true);
	}
}
