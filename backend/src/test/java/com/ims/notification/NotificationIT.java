package com.ims.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.ims.incident.Category;
import com.ims.incident.Priority;
import com.ims.support.AbstractIntegrationTest;
import com.ims.user.Role;

import tools.jackson.databind.JsonNode;

class NotificationIT extends AbstractIntegrationTest {

	private JsonNode page(Actor actor, String query) throws Exception {
		return json(get(actor, "/api/notifications" + query).andExpect(status().isOk()));
	}

	private List<JsonNode> notifications(Actor actor) throws Exception {
		return items(page(actor, "?size=100").get("content"));
	}

	private long unread(Actor actor) throws Exception {
		return json(get(actor, "/api/notifications/unread-count").andExpect(status().isOk())).get("count").asLong();
	}

	private int rowsFor(Actor actor) {
		return jdbc.queryForObject("select count(*) from notifications where user_id = ?", Integer.class, actor.id());
	}

	@Test
	void assigningNotifiesTheAssigneeOnlyAndNamesTheActor() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		Actor assignee = newActor(Role.AGENT);
		JsonNode incident = createIncident(requester);

		assign(agent, incident, assignee);

		List<JsonNode> mine = notifications(assignee);
		assertThat(mine).hasSize(1);
		JsonNode n = mine.get(0);
		assertThat(n.propertyNames()).containsExactlyInAnyOrder("id", "type", "message", "incidentId", "read", "createdAt");
		assertThat(n.get("type").asString()).isEqualTo("ASSIGNED");
		assertThat(n.get("incidentId").asLong()).isEqualTo(incident.get("id").asLong());
		assertThat(n.get("read").asBoolean()).isFalse();
		assertThat(n.get("message").asString())
				.startsWith(incident.get("key").asString() + " was assigned to you by Test AGENT ");
		assertThat(notifications(requester)).isEmpty(); // the reporter is not told about an assignment
		assertThat(notifications(agent)).isEmpty(); // and the actor never notifies themselves
	}

	@Test
	void selfAssignmentCreatesNoNotification() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		assign(agent, createIncident(requester), agent);
		assertThat(rowsFor(agent)).isZero();
	}

	@Test
	void statusChangeNotifiesTheReporterAndPublicCommentsNotifyReporterAndAssignee() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		Actor assignee = newActor(Role.AGENT);
		JsonNode incident = assign(agent, createIncident(requester), assignee);

		transition(assignee, incident, "IN_PROGRESS", null);
		assertThat(notifications(requester)).extracting(x -> x.get("type").asString()).containsExactly("STATUS_CHANGED");
		assertThat(notifications(requester).get(0).get("message").asString()).contains("was moved to in progress by");

		post(agent, "/api/incidents/" + incident.get("id").asLong() + "/comments",
				Map.of("body", "We are on it", "internal", false)).andExpect(status().isCreated());
		assertThat(notifications(requester)).extracting(x -> x.get("type").asString())
				.containsExactly("COMMENT_ADDED", "STATUS_CHANGED"); // newest first
		assertThat(notifications(assignee)).extracting(x -> x.get("type").asString())
				.containsExactly("COMMENT_ADDED", "ASSIGNED");

		// internal notes are staff-only: nobody is notified
		int before = rowsFor(requester) + rowsFor(assignee);
		post(agent, "/api/incidents/" + incident.get("id").asLong() + "/comments",
				Map.of("body", "internal remark", "internal", true)).andExpect(status().isCreated());
		assertThat(rowsFor(requester) + rowsFor(assignee)).isEqualTo(before);
	}

	@Test
	void escalationNotifiesTheAssigneeAndActiveAdminsButNotTheActorOrInactiveAdmins() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		Actor assignee = newActor(Role.AGENT);
		Actor admin = newActor(Role.ADMIN);
		Actor actingAdmin = newActor(Role.ADMIN);
		long inactiveAdmin = insertUser("inactive-admin-" + uid() + "@test.dev", Role.ADMIN, false);
		JsonNode incident = assign(agent, createIncident(requester), assignee);

		post(actingAdmin, "/api/incidents/" + incident.get("id").asLong() + "/escalate",
				Map.of("version", incident.get("version").asLong(), "reason", "customer is waiting"))
				.andExpect(status().isOk());

		assertThat(notifications(assignee)).extracting(x -> x.get("type").asString()).contains("ESCALATED");
		assertThat(notifications(admin)).extracting(x -> x.get("type").asString()).containsExactly("ESCALATED");
		assertThat(notifications(admin).get(0).get("message").asString())
				.startsWith(incident.get("key").asString() + " was escalated to P2 by Test ADMIN ");
		assertThat(rowsFor(actingAdmin)).isZero();
		assertThat(jdbc.queryForObject("select count(*) from notifications where user_id = ?", Integer.class, inactiveAdmin))
				.isZero();
		assertThat(notifications(requester)).isEmpty();
	}

	@Test
	void listUnreadCountMarkReadAndReadAll() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		Actor assignee = newActor(Role.AGENT);
		for (int i = 0; i < 3; i++) {
			assign(agent, createIncident(requester, "Pager " + uid(), Priority.P2, Category.NETWORK), assignee);
		}
		assertThat(unread(assignee)).isEqualTo(3);

		JsonNode all = page(assignee, "");
		assertThat(all.get("totalElements").asLong()).isEqualTo(3);
		assertThat(all.get("page").asInt()).isZero();
		List<Long> ids = items(all.get("content")).stream().map(x -> x.get("id").asLong()).toList();
		assertThat(ids).isSortedAccordingTo(java.util.Comparator.reverseOrder()); // newest first

		// paging
		JsonNode firstPage = page(assignee, "?size=2&page=0");
		assertThat(firstPage.get("content")).hasSize(2);
		assertThat(firstPage.get("totalPages").asInt()).isEqualTo(2);
		assertThat(page(assignee, "?size=2&page=1").get("content")).hasSize(1);

		// mark one read (idempotent) and filter
		post(assignee, "/api/notifications/" + ids.get(0) + "/read", "").andExpect(status().isNoContent());
		post(assignee, "/api/notifications/" + ids.get(0) + "/read", "").andExpect(status().isNoContent());
		assertThat(unread(assignee)).isEqualTo(2);
		JsonNode unreadOnly = page(assignee, "?unreadOnly=true");
		assertThat(unreadOnly.get("totalElements").asLong()).isEqualTo(2);
		assertThat(items(unreadOnly.get("content")).stream().map(x -> x.get("id").asLong())).doesNotContain(ids.get(0));
		JsonNode readOne = items(page(assignee, "").get("content")).stream()
				.filter(x -> x.get("id").asLong() == ids.get(0)).findFirst().orElseThrow();
		assertThat(readOne.get("read").asBoolean()).isTrue();

		// read-all
		post(assignee, "/api/notifications/read-all", "").andExpect(status().isNoContent());
		assertThat(unread(assignee)).isZero();
		assertThat(page(assignee, "?unreadOnly=true").get("content")).isEmpty();
		assertThat(page(assignee, "").get("totalElements").asLong()).isEqualTo(3); // read, not deleted
	}

	@Test
	void notificationsOfOtherUsersAreNotFoundAndUntouched() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		Actor assignee = newActor(Role.AGENT);
		Actor stranger = newActor(Role.AGENT);
		assign(agent, createIncident(requester), assignee);
		long foreignId = notifications(assignee).get(0).get("id").asLong();

		post(stranger, "/api/notifications/" + foreignId + "/read", "")
				.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
		post(stranger, "/api/notifications/" + Long.MAX_VALUE + "/read", "").andExpect(status().isNotFound());
		assertThat(unread(assignee)).isEqualTo(1); // still unread

		// read-all and the list only ever touch the caller's own rows
		post(stranger, "/api/notifications/read-all", "").andExpect(status().isNoContent());
		assertThat(unread(assignee)).isEqualTo(1);
		assertThat(notifications(stranger)).isEmpty();
		assertThat(unread(stranger)).isZero();
	}

	@Test
	void requiresAuthentication() throws Exception {
		getAnon("/api/notifications").andExpect(status().isUnauthorized());
		getAnon("/api/notifications/unread-count").andExpect(status().isUnauthorized());
		postAnon("/api/notifications/read-all", "").andExpect(status().isUnauthorized());
	}

	@Test
	void everyRoleHasItsOwnInbox() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		get(requester, "/api/notifications").andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty());
		get(requester, "/api/notifications/unread-count").andExpect(status().isOk()).andExpect(jsonPath("$.count").value(0));
	}
}
