package com.ims.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;

import com.ims.incident.Category;
import com.ims.incident.Priority;
import com.ims.support.AbstractIntegrationTest;
import com.ims.user.Role;

import tools.jackson.databind.JsonNode;

class AuditIT extends AbstractIntegrationTest {

	@Autowired
	AuditService auditService;

	@Test
	void theDatabaseRefusesToUpdateOrDeleteAuditRows() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		long id = createIncident(requester).get("id").asLong();
		assertThat(auditCount("INCIDENT_CREATED", id)).isEqualTo(1);

		assertThatThrownBy(() -> jdbc.update("update audit_events set action = 'USER_UPDATED' where entity_id = ? and entity_type = 'INCIDENT'", id))
				.isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
		assertThatThrownBy(() -> jdbc.update("update audit_events set details = '{}'::jsonb where entity_id = ? and entity_type = 'INCIDENT'", id))
				.isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
		assertThatThrownBy(() -> jdbc.update("delete from audit_events where entity_id = ? and entity_type = 'INCIDENT'", id))
				.isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");

		assertThat(auditCount("INCIDENT_CREATED", id)).isEqualTo(1);
	}

	@Test
	void detailsRoundTripAsAJsonObject() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		JsonNode incident = createIncident(requester, "Round trip " + uid(), Priority.P2, Category.NETWORK);
		JsonNode history = json(get(agent, "/api/incidents/" + incident.get("id").asLong() + "/history"));
		JsonNode created = items(history).get(0);
		assertThat(created.get("details").isObject()).isTrue();
		assertThat(created.get("details").get("title").asString()).isEqualTo(incident.get("title").asString());
		assertThat(jdbc.queryForObject("select details->>'category' from audit_events where entity_id = ? and action = 'INCIDENT_CREATED'",
				String.class, incident.get("id").asLong())).isEqualTo("NETWORK");
	}

	@Test
	void adminCanFilterTheGlobalAuditLogAndGetsNewestFirst() throws Exception {
		Actor admin = newActor(Role.ADMIN);
		Actor agent = newActor(Role.AGENT);
		JsonNode incident = createIncident(newActor(Role.REQUESTER));
		long id = incident.get("id").asLong();
		JsonNode assigned = assign(agent, incident, agent);
		transition(agent, assigned, "IN_PROGRESS", null);

		JsonNode all = json(get(admin, "/api/audit?entityType=INCIDENT&entityId=" + id).andExpect(status().isOk()));
		assertThat(all.get("totalElements").asLong()).isEqualTo(3);
		assertThat(items(all.get("content")).stream().map(n -> n.get("action").asString()).toList())
				.containsExactly("INCIDENT_STATUS_CHANGED", "INCIDENT_ASSIGNED", "INCIDENT_CREATED");

		assertThat(json(get(admin, "/api/audit?entityType=INCIDENT&entityId=" + id + "&action=INCIDENT_ASSIGNED")).get("totalElements").asLong())
				.isEqualTo(1);
		JsonNode byActor = json(get(admin, "/api/audit?entityId=" + id + "&entityType=INCIDENT&actorId=" + agent.id()));
		assertThat(byActor.get("totalElements").asLong()).isEqualTo(2);
		assertThat(items(byActor.get("content")).get(0).get("actor").get("email").asString()).isEqualTo(agent.email());

		Instant before = Instant.now().minusSeconds(3600);
		Instant future = Instant.now().plusSeconds(3600);
		assertThat(json(get(admin, "/api/audit?entityType=INCIDENT&entityId=" + id + "&from=" + before + "&to=" + future)).get("totalElements").asLong())
				.isEqualTo(3);
		assertThat(json(get(admin, "/api/audit?entityType=INCIDENT&entityId=" + id + "&from=" + future)).get("totalElements").asLong()).isZero();
		assertThat(json(get(admin, "/api/audit?entityType=INCIDENT&entityId=" + id + "&to=" + before)).get("totalElements").asLong()).isZero();

		JsonNode oldestFirst = json(get(admin, "/api/audit?entityType=INCIDENT&entityId=" + id + "&sort=createdAt,asc&size=2"));
		assertThat(oldestFirst.get("content").size()).isEqualTo(2);
		assertThat(oldestFirst.get("totalPages").asInt()).isEqualTo(2);
		assertThat(oldestFirst.get("content").get(0).get("action").asString()).isEqualTo("INCIDENT_CREATED");
	}

	@Test
	void auditQueryParametersAreValidated() throws Exception {
		Actor admin = newActor(Role.ADMIN);
		for (String q : List.of("action=NOT_AN_ACTION", "entityType=TOASTER", "from=yesterday", "entityId=abc", "sort=details,asc")) {
			get(admin, "/api/audit?" + q).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"));
		}
	}

	@Test
	void historyIsStaffOnlyAndMissingIncidentsAre404() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		long id = createIncident(requester).get("id").asLong();
		get(requester, "/api/incidents/" + id + "/history").andExpect(status().isForbidden());
		get(agent, "/api/incidents/" + id + "/history").andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
		get(agent, "/api/incidents/" + Long.MAX_VALUE + "/history").andExpect(status().isNotFound());
	}

	@Test
	void aRolledBackMutationLeavesNoAuditRowBehind() throws Exception {
		Actor agent = newActor(Role.AGENT);
		JsonNode incident = createIncident(newActor(Role.REQUESTER));
		long id = incident.get("id").asLong();
		int before = jdbc.queryForObject("select count(*) from audit_events where entity_id = ? and entity_type = 'INCIDENT'", Integer.class, id);

		// valid request, but the assignee check fails after the incident was loaded: nothing may be persisted
		post(agent, "/api/incidents/" + id + "/assign", Map.of("version", 0, "assigneeId", 999_999_999L))
				.andExpect(status().isUnprocessableContent());
		post(agent, "/api/incidents/" + id + "/transition", Map.of("version", 7, "targetStatus", "IN_PROGRESS"))
				.andExpect(status().isConflict());

		int after = jdbc.queryForObject("select count(*) from audit_events where entity_id = ? and entity_type = 'INCIDENT'", Integer.class, id);
		assertThat(after).isEqualTo(before);
	}

	@Test
	void auditRowsCannotBeWrittenOutsideATransaction() {
		assertThatThrownBy(() -> auditService.record(null, AuditAction.USER_UPDATED, AuditEntityType.USER, 1, Map.of()))
				.hasMessageContaining("transaction");
	}

}
