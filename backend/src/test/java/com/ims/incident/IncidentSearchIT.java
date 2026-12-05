package com.ims.incident;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.ims.support.AbstractIntegrationTest;
import com.ims.user.Role;

import jakarta.persistence.EntityManagerFactory;
import tools.jackson.databind.JsonNode;

class IncidentSearchIT extends AbstractIntegrationTest {

	@Autowired
	EntityManagerFactory emf;

	private static String enc(String s) {
		// MockMvc decodes a query with UriUtils, which keeps "+" literal, so spaces must be %20
		return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
	}

	private JsonNode list(Actor who, String query) throws Exception {
		return json(get(who, "/api/incidents?" + query).andExpect(status().isOk()));
	}

	private static List<Long> ids(JsonNode page) {
		return items(page.get("content")).stream().map(n -> n.get("id").asLong()).toList();
	}

	// ------------------------------------------------------------------ search

	@Test
	void searchIsACaseInsensitiveSubstringOnTitleOrDescription() throws Exception {
		Actor agent = newActor(Role.AGENT);
		Actor requester = newActor(Role.REQUESTER);
		String t = "Zq" + uid();
		JsonNode inTitle = createIncident(requester, "Printer " + t.toUpperCase() + " jammed", Priority.P3, Category.HARDWARE);
		long inDescription = json(post(requester, "/api/incidents", Map.of("title", "Something unrelated " + uid(),
				"description", "the culprit is " + t.toLowerCase() + " somewhere", "priority", "P3", "category", "OTHER")))
				.get("id").asLong();
		createIncident(requester, "Unrelated " + uid(), Priority.P3, Category.OTHER);

		for (String q : List.of(t, t.toUpperCase(), t.toLowerCase(), t.substring(1, t.length() - 1))) {
			assertThat(ids(list(agent, "q=" + enc(q)))).as("q=" + q)
					.containsExactlyInAnyOrder(inTitle.get("id").asLong(), inDescription);
		}
		assertThat(ids(list(agent, "q=" + enc(t + "nomatch")))).isEmpty();
	}

	@Test
	void likeMetacharactersInTheQueryAreLiteral() throws Exception {
		Actor agent = newActor(Role.AGENT);
		Actor requester = newActor(Role.REQUESTER);
		String t = "esc" + uid();
		long percent = createIncident(requester, "Disk 100% full " + t, Priority.P3, Category.HARDWARE).get("id").asLong();
		long noPercent = createIncident(requester, "Disk 1000 full " + t, Priority.P3, Category.HARDWARE).get("id").asLong();
		long underscore = createIncident(requester, "snake_case " + t, Priority.P3, Category.SOFTWARE).get("id").asLong();
		long other = createIncident(requester, "snakeXcase " + t, Priority.P3, Category.SOFTWARE).get("id").asLong();
		long backslash = createIncident(requester, "path C:\\temp\\x " + t, Priority.P3, Category.SOFTWARE).get("id").asLong();
		long slashless = createIncident(requester, "path C:temp x " + t, Priority.P3, Category.SOFTWARE).get("id").asLong();

		assertThat(ids(list(agent, "q=" + enc("100% full " + t)))).containsExactly(percent).doesNotContain(noPercent);
		assertThat(ids(list(agent, "q=" + enc("snake_case " + t)))).containsExactly(underscore).doesNotContain(other);
		assertThat(ids(list(agent, "q=" + enc("C:\\temp\\x " + t)))).containsExactly(backslash).doesNotContain(slashless);
		// "%" and "_" alone would match everything if they were wildcards
		for (String lone : List.of("%", "_", "\\")) {
			JsonNode page = list(agent, "q=" + enc(lone) + "&size=100");
			for (JsonNode n : items(page.get("content"))) {
				assertThat(n.get("title").asString()).as("q=" + lone).contains(lone);
			}
		}
		assertThat(ids(list(agent, "q=" + enc("%" + t)))).isEmpty();
	}

	@Test
	void blankQueryIsIgnored() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		createIncident(requester);
		assertThat(list(requester, "q=%20%20").get("totalElements").asLong()).isEqualTo(1);
	}

	// ------------------------------------------------------------------ filters

	@Test
	void filtersByStatusPriorityCategoryAssigneeAndReporter() throws Exception {
		Actor agent = newActor(Role.AGENT);
		Actor otherAgent = newActor(Role.AGENT);
		Actor r1 = newActor(Role.REQUESTER);
		Actor r2 = newActor(Role.REQUESTER);
		String t = "flt" + uid();
		JsonNode a = createIncident(r1, "A " + t, Priority.P1, Category.NETWORK);
		JsonNode b = createIncident(r1, "B " + t, Priority.P2, Category.HARDWARE);
		JsonNode c = createIncident(r2, "C " + t, Priority.P3, Category.NETWORK);
		JsonNode d = createIncident(r2, "D " + t, Priority.P4, Category.SECURITY);
		a = assign(agent, a, agent);
		transition(agent, a, "IN_PROGRESS", null);
		assign(agent, b, otherAgent);
		long ia = a.get("id").asLong(), ib = b.get("id").asLong(), ic = c.get("id").asLong(), id = d.get("id").asLong();

		assertThat(ids(list(agent, "q=" + t))).containsExactlyInAnyOrder(ia, ib, ic, id);
		assertThat(ids(list(agent, "q=" + t + "&status=IN_PROGRESS"))).containsExactly(ia);
		assertThat(ids(list(agent, "q=" + t + "&status=OPEN"))).containsExactlyInAnyOrder(ib, ic, id);
		assertThat(ids(list(agent, "q=" + t + "&status=OPEN&status=IN_PROGRESS"))).hasSize(4);
		assertThat(ids(list(agent, "q=" + t + "&priority=P1&priority=P3"))).containsExactlyInAnyOrder(ia, ic);
		assertThat(ids(list(agent, "q=" + t + "&category=NETWORK"))).containsExactlyInAnyOrder(ia, ic);
		assertThat(ids(list(agent, "q=" + t + "&assigneeId=" + otherAgent.id()))).containsExactly(ib);
		assertThat(ids(list(agent, "q=" + t + "&reporterId=" + r2.id()))).containsExactlyInAnyOrder(ic, id);
		assertThat(ids(list(agent, "q=" + t + "&unassigned=true"))).containsExactlyInAnyOrder(ic, id);
		assertThat(ids(list(agent, "q=" + t + "&mine=true"))).containsExactly(ia);
		assertThat(ids(list(otherAgent, "q=" + t + "&mine=true"))).containsExactly(ib);
		assertThat(ids(list(agent, "q=" + t + "&category=NETWORK&priority=P3&reporterId=" + r2.id()))).containsExactly(ic);
		assertThat(ids(list(agent, "q=" + t + "&unassigned=false"))).hasSize(4);
	}

	@Test
	void breachedFilterMatchesTheSameDefinitionAsSlaState() throws Exception {
		Actor agent = newActor(Role.AGENT);
		Actor requester = newActor(Role.REQUESTER);
		String t = "br" + uid();
		long healthy = createIncident(requester, "healthy " + t, Priority.P3, Category.OTHER).get("id").asLong();
		long overdue = createIncident(requester, "overdue " + t, Priority.P3, Category.OTHER).get("id").asLong();
		long flagged = createIncident(requester, "flagged " + t, Priority.P3, Category.OTHER).get("id").asLong();
		long lateResolved = resolvedIncident(agent, requester, "late " + t);
		long timelyResolved = resolvedIncident(agent, requester, "timely " + t);

		jdbc.update("update incidents set resolution_due_at = now() - interval '1 hour' where id = ?", overdue);
		jdbc.update("update incidents set sla_breached = true where id = ?", flagged);
		jdbc.update("update incidents set resolution_due_at = resolved_at - interval '1 minute' where id = ?", lateResolved);

		assertThat(ids(list(agent, "q=" + t + "&breached=true"))).containsExactlyInAnyOrder(overdue, flagged, lateResolved);
		assertThat(ids(list(agent, "q=" + t))).contains(healthy, timelyResolved);
		for (JsonNode n : items(list(agent, "q=" + t + "&breached=true").get("content"))) {
			assertThat(n.get("slaState").asString()).isEqualTo("BREACHED");
		}
		assertThat(getIncident(agent, timelyResolved).get("slaState").asString()).isEqualTo("MET");
	}

	private long resolvedIncident(Actor agent, Actor requester, String title) throws Exception {
		JsonNode i = createIncident(requester, title, Priority.P3, Category.OTHER);
		i = transition(agent, i, "IN_PROGRESS", null);
		i = transition(agent, i, "RESOLVED", "done");
		return i.get("id").asLong();
	}

	@Test
	void requestersAreAlwaysPinnedToTheirOwnIncidentsWhateverTheyAskFor() throws Exception {
		Actor r1 = newActor(Role.REQUESTER);
		Actor r2 = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		String t = "pin" + uid();
		long mine = createIncident(r1, "mine " + t, Priority.P3, Category.OTHER).get("id").asLong();
		long theirs = createIncident(r2, "theirs " + t, Priority.P3, Category.OTHER).get("id").asLong();

		assertThat(ids(list(r1, "q=" + t))).containsExactly(mine);
		assertThat(ids(list(r1, "q=" + t + "&reporterId=" + r2.id()))).containsExactly(mine);
		assertThat(ids(list(r1, "q=" + t + "&mine=true"))).containsExactly(mine);
		assertThat(ids(list(r1, "q=" + t + "&assigneeId=" + agent.id()))).isEmpty();
		assertThat(ids(list(agent, "q=" + t))).containsExactlyInAnyOrder(mine, theirs);
	}

	// ------------------------------------------------------------------ sorting and paging

	@Test
	void sortsByWhitelistedFieldsAndRejectsAnythingElse() throws Exception {
		Actor agent = newActor(Role.AGENT);
		Actor requester = newActor(Role.REQUESTER);
		String t = "srt" + uid();
		long p3 = createIncident(requester, "x " + t, Priority.P3, Category.OTHER).get("id").asLong();
		long p1 = createIncident(requester, "y " + t, Priority.P1, Category.OTHER).get("id").asLong();
		long p2 = createIncident(requester, "z " + t, Priority.P2, Category.OTHER).get("id").asLong();

		assertThat(ids(list(agent, "q=" + t))).containsExactly(p2, p1, p3); // default: newest first
		assertThat(ids(list(agent, "q=" + t + "&sort=createdAt,asc"))).containsExactly(p3, p1, p2);
		assertThat(ids(list(agent, "q=" + t + "&sort=priority,asc"))).containsExactly(p1, p2, p3);
		assertThat(ids(list(agent, "q=" + t + "&sort=priority,desc"))).containsExactly(p3, p2, p1);
		assertThat(ids(list(agent, "q=" + t + "&sort=priority,asc&sort=createdAt,desc"))).containsExactly(p1, p2, p3);
		for (String ok : List.of("updatedAt,desc", "status,asc", "resolutionDueAt,asc")) {
			get(agent, "/api/incidents?q=" + t + "&sort=" + ok).andExpect(status().isOk());
		}
		for (String bad : List.of("title,asc", "reporter.passwordHash,asc", "nonsense", "description,desc")) {
			get(agent, "/api/incidents?q=" + t + "&sort=" + enc(bad)).andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.code").value("BAD_REQUEST"));
		}
	}

	@Test
	void paginatesWithoutGapsOrOverlapsAndReportsTotals() throws Exception {
		Actor agent = newActor(Role.AGENT);
		Actor requester = newActor(Role.REQUESTER);
		String t = "pg" + uid();
		for (int i = 0; i < 7; i++) {
			createIncident(requester, "item " + i + " " + t, Priority.P3, Category.OTHER);
		}

		Set<Long> seen = new HashSet<>();
		List<Integer> pageSizes = new ArrayList<>();
		for (int page = 0; page < 3; page++) {
			JsonNode p = list(agent, "q=" + t + "&size=3&page=" + page);
			assertThat(p.get("page").asInt()).isEqualTo(page);
			assertThat(p.get("size").asInt()).isEqualTo(3);
			assertThat(p.get("totalElements").asLong()).isEqualTo(7);
			assertThat(p.get("totalPages").asInt()).isEqualTo(3);
			pageSizes.add(p.get("content").size());
			ids(p).forEach(id -> assertThat(seen.add(id)).as("duplicate across pages: " + id).isTrue());
		}
		assertThat(pageSizes).containsExactly(3, 3, 1);
		assertThat(seen).hasSize(7);
		assertThat(list(agent, "q=" + t + "&size=3&page=9").get("content").size()).isZero();
	}

	@Test
	void pageSizeIsCappedAndDefaultsAreApplied() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		createIncident(requester);
		JsonNode capped = list(requester, "size=1000");
		assertThat(capped.get("size").asInt()).isEqualTo(100);
		JsonNode defaults = list(requester, "");
		assertThat(defaults.get("size").asInt()).isEqualTo(20);
		assertThat(defaults.get("page").asInt()).isZero();
		assertThat(defaults.propertyNames()).containsExactlyInAnyOrder("content", "page", "size", "totalElements", "totalPages");
	}

	@Test
	void summariesCarryTheContractFieldsAndNoDescription() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		JsonNode created = createIncident(requester);
		JsonNode first = items(list(requester, "").get("content")).get(0);
		assertThat(first.propertyNames()).containsExactlyInAnyOrder("id", "key", "title", "status", "priority",
				"category", "reporter", "assignee", "escalationLevel", "resolutionDueAt", "slaState", "slaBreached",
				"createdAt", "updatedAt", "version");
		assertThat(first.get("key").asString()).isEqualTo("INC-" + created.get("id").asLong());
		assertThat(first.get("reporter").propertyNames()).containsExactlyInAnyOrder("id", "fullName", "email");
	}

	@Test
	void badFilterValuesAreRejectedAsBadRequests() throws Exception {
		Actor agent = newActor(Role.AGENT);
		for (String q : List.of("status=NOPE", "priority=P9", "category=SPACE", "assigneeId=abc", "breached=maybe")) {
			get(agent, "/api/incidents?" + q).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"));
		}
	}

	// ------------------------------------------------------------------ performance guard

	@Test
	void listingDoesNotIssueOneQueryPerRow() throws Exception {
		Actor agent = newActor(Role.AGENT);
		Actor agent2 = newActor(Role.AGENT);
		String t = "n1" + uid();
		for (int i = 0; i < 6; i++) {
			Actor reporter = newActor(Role.REQUESTER); // a distinct reporter per row
			JsonNode inc = createIncident(reporter, "row " + i + " " + t, Priority.P3, Category.OTHER);
			assign(agent, inc, i % 2 == 0 ? agent : agent2); // and assignees
		}

		var stats = emf.unwrap(SessionFactory.class).getStatistics();
		stats.clear();
		JsonNode page = list(agent, "q=" + t + "&size=20");
		long statements = stats.getPrepareStatementCount();

		assertThat(page.get("content").size()).isEqualTo(6);
		for (JsonNode n : items(page.get("content"))) {
			assertThat(n.get("reporter").get("email").asString()).isNotBlank();
			assertThat(n.get("assignee").get("email").asString()).isNotBlank();
		}
		// one select with reporter and assignee joined (plus at most a count query); lazy loading would add 6-12 more
		assertThat(statements).isLessThanOrEqualTo(2);
	}
}
