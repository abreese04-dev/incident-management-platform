package com.ims.incident;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import com.ims.support.AbstractIntegrationTest;
import com.ims.user.Role;

import tools.jackson.databind.JsonNode;

class RbacIT extends AbstractIntegrationTest {

	@Test
	void requesterGetsNotFoundForSomeoneElsesIncidentOnEveryIncidentEndpoint() throws Exception {
		Actor owner = newActor(Role.REQUESTER);
		Actor stranger = newActor(Role.REQUESTER);
		JsonNode incident = createIncident(owner);
		String base = "/api/incidents/" + incident.get("id").asLong();

		get(stranger, base).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
		get(stranger, base + "/comments").andExpect(status().isNotFound());
		post(stranger, base + "/comments", Map.of("body", "hi", "internal", false)).andExpect(status().isNotFound());
		post(stranger, base + "/transition", Map.of("version", 0, "targetStatus", "CLOSED")).andExpect(status().isNotFound());

		// and the owner still can
		get(owner, base).andExpect(status().isOk());
	}

	@Test
	void notFoundForAnotherUsersIncidentIsIndistinguishableFromAMissingOne() throws Exception {
		Actor owner = newActor(Role.REQUESTER);
		Actor stranger = newActor(Role.REQUESTER);
		long id = createIncident(owner).get("id").asLong();

		String hidden = get(stranger, "/api/incidents/" + id).andReturn().getResponse().getContentAsString();
		String missing = get(stranger, "/api/incidents/" + Long.MAX_VALUE).andReturn().getResponse().getContentAsString();
		assertThat(json.readTree(hidden).get("code")).isEqualTo(json.readTree(missing).get("code"));
		assertThat(json.readTree(hidden).get("status")).isEqualTo(json.readTree(missing).get("status"));
	}

	@Test
	void staffCanSeeAnyIncident() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		long id = createIncident(requester).get("id").asLong();
		for (Role role : List.of(Role.AGENT, Role.ADMIN)) {
			get(newActor(role), "/api/incidents/" + id).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
		}
	}

	@Test
	void requesterIsForbiddenFromEveryStaffEndpoint() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		JsonNode incident = createIncident(requester);
		String base = "/api/incidents/" + incident.get("id").asLong();

		get(requester, base + "/history").andExpect(status().isForbidden());
		patch(requester, base, Map.of("version", 0, "title", "Hacked title")).andExpect(status().isForbidden());
		post(requester, base + "/assign", Map.of("version", 0, "assigneeId", requester.id())).andExpect(status().isForbidden());
		post(requester, base + "/escalate", Map.of("version", 0, "reason", "because")).andExpect(status().isForbidden());
		get(requester, "/api/users").andExpect(status().isForbidden());
		get(requester, "/api/sla-policies").andExpect(status().isForbidden());
		get(requester, "/api/audit").andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"))
				.andExpect(jsonPath("$.status").value(403))
				.andExpect(jsonPath("$.requestId").exists())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

		// the incident was not touched by the rejected calls
		assertThat(getIncident(requester, incident.get("id").asLong()).get("version").asLong()).isZero();
	}

	@Test
	void agentIsForbiddenFromAdminEndpoints() throws Exception {
		Actor agent = newActor(Role.AGENT);
		Actor target = newActor(Role.REQUESTER);

		post(agent, "/api/users", Map.of("email", "x-" + uid() + "@test.dev", "password", PASSWORD, "fullName", "X",
				"role", "AGENT")).andExpect(status().isForbidden());
		patch(agent, "/api/users/" + target.id(), Map.of("active", false)).andExpect(status().isForbidden());
		get(agent, "/api/audit").andExpect(status().isForbidden());
		put(agent, "/api/sla-policies/P1", Map.of("responseMinutes", 5, "resolutionMinutes", 60)).andExpect(status().isForbidden());

		// but staff endpoints work
		get(agent, "/api/users").andExpect(status().isOk());
		get(agent, "/api/sla-policies").andExpect(status().isOk());
	}

	@Test
	void adminCanReachAdminEndpoints() throws Exception {
		Actor admin = newActor(Role.ADMIN);
		get(admin, "/api/audit").andExpect(status().isOk());
		get(admin, "/api/users").andExpect(status().isOk());
	}

	@Test
	void requesterCannotPostInternalNotesAndTheyAreNotRecorded() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		long id = createIncident(requester).get("id").asLong();

		post(requester, "/api/incidents/" + id + "/comments", Map.of("body", "sneaky internal", "internal", true))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));

		assertThat(jdbc.queryForObject("select count(*) from incident_comments where incident_id = ?", Integer.class, id)).isZero();
		assertThat(auditCount("COMMENT_ADDED", id)).isZero();
	}

	@Test
	void requesterNeverSeesInternalNotesButStaffDo() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		long id = createIncident(requester).get("id").asLong();
		String comments = "/api/incidents/" + id + "/comments";

		post(agent, comments, Map.of("body", "Public reply", "internal", false)).andExpect(status().isCreated())
				.andExpect(jsonPath("$.internal").value(false));
		post(agent, comments, Map.of("body", "Private staff note", "internal", true)).andExpect(status().isCreated())
				.andExpect(jsonPath("$.internal").value(true))
				.andExpect(jsonPath("$.author.id").value(agent.id()));
		post(requester, comments, Map.of("body", "Thanks!", "internal", false)).andExpect(status().isCreated());

		List<String> forRequester = items(json(get(requester, comments))).stream().map(n -> n.get("body").asString()).toList();
		assertThat(forRequester).containsExactly("Public reply", "Thanks!");

		JsonNode forStaff = json(get(agent, comments));
		assertThat(items(forStaff).stream().map(n -> n.get("body").asString()).toList())
				.containsExactly("Public reply", "Private staff note", "Thanks!");
		assertThat(items(forStaff).get(1).get("internal").asBoolean()).isTrue();
	}

	@Test
	void requesterCanOnlyListTheirOwnIncidentsEvenWhenAskingForSomeoneElses() throws Exception {
		Actor a = newActor(Role.REQUESTER);
		Actor b = newActor(Role.REQUESTER);
		String token = "rbac" + uid();
		createIncident(a, "Mine " + token, Priority.P3, Category.OTHER);
		createIncident(b, "Theirs " + token, Priority.P3, Category.OTHER);

		JsonNode page = json(get(a, "/api/incidents?q=" + token + "&reporterId=" + b.id()));
		assertThat(titles(page)).containsExactly("Mine " + token);

		JsonNode staffView = json(get(newActor(Role.AGENT), "/api/incidents?q=" + token));
		assertThat(titles(staffView)).hasSize(2);
	}

	@Test
	void anonymousUsersAreRejectedEverywhereExceptThePublicEndpoints() throws Exception {
		getAnon("/api/incidents").andExpect(status().isUnauthorized());
		getAnon("/api/users").andExpect(status().isUnauthorized());
		getAnon("/api/audit").andExpect(status().isUnauthorized());
		getAnon("/api/sla-policies").andExpect(status().isUnauthorized());
		postAnon("/api/incidents", Map.of("title", "x")).andExpect(status().isUnauthorized());
		getAnon("/swagger-ui/index.html").andExpect(status().isOk());
	}
}
