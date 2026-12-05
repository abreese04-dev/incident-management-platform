package com.ims.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.ims.incident.Category;
import com.ims.incident.Priority;
import com.ims.incident.Status;
import com.ims.support.AbstractIntegrationTest;
import com.ims.user.Role;

import tools.jackson.databind.JsonNode;

/**
 * The database is shared with every other integration test, so absolute numbers are unknown: structure is asserted
 * as-is and figures as deltas between two uncached reads around the test's own writes.
 */
class AnalyticsIT extends AbstractIntegrationTest {

	@Autowired
	CacheManager caches;
	@Autowired
	StringRedisTemplate redis;

	/** An uncached read: the cache is emptied first. */
	private JsonNode fresh(Actor actor, int days) throws Exception {
		caches.getCache(AnalyticsService.CACHE).invalidate();
		return json(get(actor, "/api/analytics/summary?days=" + days).andExpect(status().isOk()));
	}

	private static long n(JsonNode node, String... path) {
		JsonNode current = node;
		for (String p : path) {
			current = current.get(p);
		}
		return current.asLong();
	}

	private static LocalDate todayUtc() {
		return Instant.now().atOffset(ZoneOffset.UTC).toLocalDate();
	}

	@Test
	void hasEveryKeyOfTheContractAndZeroFilledSortedDailyVolume() throws Exception {
		Actor agent = newActor(Role.AGENT);
		JsonNode s = fresh(agent, 7);

		assertThat(s.propertyNames()).containsExactlyInAnyOrder("windowDays", "generatedAt", "openIncidents",
				"unassignedIncidents", "breachedOpenIncidents", "createdInWindow", "resolvedInWindow", "slaCompliancePercent",
				"meanTimeToResolveMinutes", "meanTimeToRespondMinutes", "byStatus", "byPriority", "byCategory", "dailyVolume",
				"agentWorkload");
		assertThat(s.get("windowDays").asInt()).isEqualTo(7);
		assertThat(Instant.parse(s.get("generatedAt").asString())).isBetween(Instant.now().minusSeconds(60), Instant.now().plusSeconds(5));

		assertThat(s.get("byStatus").propertyNames()).containsExactly(
				java.util.Arrays.stream(Status.values()).map(Enum::name).toArray(String[]::new));
		assertThat(s.get("byPriority").propertyNames()).containsExactly(
				java.util.Arrays.stream(Priority.values()).map(Enum::name).toArray(String[]::new));
		assertThat(s.get("byCategory").propertyNames()).containsExactly(
				java.util.Arrays.stream(Category.values()).map(Enum::name).toArray(String[]::new));
		for (String map : List.of("byStatus", "byPriority", "byCategory")) {
			s.get(map).forEach(v -> assertThat(v.isIntegralNumber() && v.asLong() >= 0).isTrue());
		}

		JsonNode daily = s.get("dailyVolume");
		assertThat(daily).hasSize(7);
		List<LocalDate> dates = new ArrayList<>();
		for (JsonNode d : daily) {
			assertThat(d.propertyNames()).containsExactly("date", "created", "resolved");
			assertThat(d.get("date").asString()).matches("\\d{4}-\\d{2}-\\d{2}");
			assertThat(d.get("created").asLong()).isNotNegative();
			dates.add(LocalDate.parse(d.get("date").asString()));
		}
		assertThat(dates).isSorted(); // oldest first
		for (int i = 1; i < dates.size(); i++) {
			assertThat(dates.get(i)).isEqualTo(dates.get(i - 1).plusDays(1)); // no gaps: zero-filled
		}
		assertThat(dates.get(6)).isIn(todayUtc(), todayUtc().minusDays(1)); // (midnight rollover safe)
		// the daily series adds up to the window totals
		assertThat(items(daily).stream().mapToLong(d -> d.get("created").asLong()).sum()).isEqualTo(n(s, "createdInWindow"));
		assertThat(items(daily).stream().mapToLong(d -> d.get("resolved").asLong()).sum()).isEqualTo(n(s, "resolvedInWindow"));
		assertThat(n(s, "byCategory", "SECURITY") + n(s, "byCategory", "NETWORK") + n(s, "byCategory", "HARDWARE")
				+ n(s, "byCategory", "SOFTWARE") + n(s, "byCategory", "ACCESS") + n(s, "byCategory", "OTHER"))
				.isEqualTo(n(s, "createdInWindow"));
		assertThat(n(s, "byPriority", "P1") + n(s, "byPriority", "P2") + n(s, "byPriority", "P3") + n(s, "byPriority", "P4"))
				.isEqualTo(n(s, "openIncidents"));
		assertThat(n(s, "byStatus", "OPEN") + n(s, "byStatus", "IN_PROGRESS") + n(s, "byStatus", "ON_HOLD"))
				.isEqualTo(n(s, "openIncidents"));
	}

	@Test
	void defaultWindowIsThirtyDays() throws Exception {
		Actor agent = newActor(Role.AGENT);
		caches.getCache(AnalyticsService.CACHE).invalidate();
		JsonNode s = json(get(agent, "/api/analytics/summary").andExpect(status().isOk()));
		assertThat(s.get("windowDays").asInt()).isEqualTo(30);
		assertThat(s.get("dailyVolume")).hasSize(30);
	}

	@Test
	void figuresMoveByExactlyWhatTheTestDid() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agentA = newActor(Role.AGENT);
		Actor agentB = newActor(Role.AGENT); // never gets work
		long inactiveAgent = insertUser("inactive-agent-" + uid() + "@test.dev", Role.AGENT, false);
		JsonNode before = fresh(agentA, 30);

		JsonNode unassigned = createIncident(requester, "Unassigned " + uid(), Priority.P1, Category.SECURITY);
		JsonNode toResolve = assign(agentA, createIncident(requester, "To resolve " + uid(), Priority.P2, Category.NETWORK), agentA);
		JsonNode overdue = assign(agentA, createIncident(requester, "Overdue " + uid(), Priority.P2, Category.NETWORK), agentA);
		JsonNode working = transition(agentA, toResolve, "IN_PROGRESS", null);
		transition(agentA, working, "RESOLVED", "rebooted");
		jdbc.update("update incidents set resolution_due_at = now() - interval '1 hour' where id = ?", overdue.get("id").asLong());
		post(agentA, "/api/incidents/" + unassigned.get("id").asLong() + "/comments", Map.of("body", "ack", "internal", false))
				.andExpect(status().isCreated());

		JsonNode after = fresh(agentA, 30);

		assertThat(n(after, "openIncidents") - n(before, "openIncidents")).isEqualTo(2); // unassigned + overdue
		assertThat(n(after, "unassignedIncidents") - n(before, "unassignedIncidents")).isEqualTo(1);
		assertThat(n(after, "breachedOpenIncidents") - n(before, "breachedOpenIncidents")).isEqualTo(1);
		assertThat(n(after, "createdInWindow") - n(before, "createdInWindow")).isEqualTo(3);
		assertThat(n(after, "resolvedInWindow") - n(before, "resolvedInWindow")).isEqualTo(1);
		assertThat(n(after, "byStatus", "OPEN") - n(before, "byStatus", "OPEN")).isEqualTo(2);
		assertThat(n(after, "byStatus", "RESOLVED") - n(before, "byStatus", "RESOLVED")).isEqualTo(1);
		assertThat(n(after, "byPriority", "P1") - n(before, "byPriority", "P1")).isEqualTo(1);
		assertThat(n(after, "byPriority", "P2") - n(before, "byPriority", "P2")).isEqualTo(1);
		assertThat(n(after, "byCategory", "SECURITY") - n(before, "byCategory", "SECURITY")).isEqualTo(1);
		assertThat(n(after, "byCategory", "NETWORK") - n(before, "byCategory", "NETWORK")).isEqualTo(2);

		JsonNode today = items(after.get("dailyVolume")).get(29);
		JsonNode todayBefore = items(before.get("dailyVolume")).get(29);
		if (today.get("date").asString().equals(todayBefore.get("date").asString())) { // not across midnight
			assertThat(today.get("created").asLong() - todayBefore.get("created").asLong()).isEqualTo(3);
			assertThat(today.get("resolved").asLong() - todayBefore.get("resolved").asLong()).isEqualTo(1);
		}

		// workload: left join over active staff only, busiest first
		List<JsonNode> workload = items(after.get("agentWorkload"));
		assertThat(workload).extracting(w -> w.get("agent").get("id").asLong()).contains(agentA.id(), agentB.id())
				.doesNotContain(inactiveAgent, requester.id());
		JsonNode a = workload.stream().filter(w -> w.get("agent").get("id").asLong() == agentA.id()).findFirst().orElseThrow();
		JsonNode b = workload.stream().filter(w -> w.get("agent").get("id").asLong() == agentB.id()).findFirst().orElseThrow();
		assertThat(a.get("open").asLong()).isEqualTo(1); // only the overdue one is still open
		assertThat(b.get("open").asLong()).isZero();
		assertThat(a.get("agent").propertyNames()).containsExactlyInAnyOrder("id", "fullName", "email");
		assertThat(workload.stream().map(w -> w.get("open").asLong()).toList()).isSortedAccordingTo(java.util.Comparator.reverseOrder());
		assertThat(workload.indexOf(a)).isLessThan(workload.indexOf(b));
	}

	@Test
	void meansAndComplianceMatchAnIndependentComputation() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		JsonNode created = createIncident(requester);
		post(agent, "/api/incidents/" + created.get("id").asLong() + "/comments", Map.of("body", "ack", "internal", false))
				.andExpect(status().isCreated());
		JsonNode working = transition(agent, getIncident(agent, created.get("id").asLong()), "IN_PROGRESS", null);
		transition(agent, working, "RESOLVED", "done");

		JsonNode s = fresh(agent, 30);

		Instant windowStart = todayUtc().minusDays(29).atStartOfDay().toInstant(ZoneOffset.UTC);
		java.sql.Timestamp from = java.sql.Timestamp.from(windowStart);
		Double mttrMinutes = jdbc.queryForObject("select extract(epoch from avg(resolved_at - created_at)) / 60 "
				+ "from incidents where resolved_at >= ?", Double.class, from);
		Double mttaMinutes = jdbc.queryForObject("select extract(epoch from avg(first_response_at - created_at)) / 60 "
				+ "from incidents where created_at >= ? and first_response_at is not null", Double.class, from);
		long resolved = jdbc.queryForObject("select count(*) from incidents where resolved_at >= ?", Long.class, from);
		long met = jdbc.queryForObject("select count(*) from incidents where resolved_at >= ? and resolved_at <= resolution_due_at "
				+ "and not sla_breached", Long.class, from);

		assertThat(s.get("meanTimeToResolveMinutes").asDouble()).isCloseTo(mttrMinutes, within(0.06));
		assertThat(s.get("meanTimeToRespondMinutes").asDouble()).isCloseTo(mttaMinutes, within(0.06));
		assertThat(s.get("slaCompliancePercent").asDouble()).isCloseTo(met * 100.0 / resolved, within(0.06));
		assertThat(s.get("resolvedInWindow").asLong()).isEqualTo(resolved);
	}

	@Test
	void theSummaryIsCachedForThirtySecondsPerWindowSize() throws Exception {
		Actor agent = newActor(Role.AGENT);
		caches.getCache(AnalyticsService.CACHE).invalidate();
		assertThat(redis.keys("ims:analytics::*")).isEmpty();

		JsonNode first = json(get(agent, "/api/analytics/summary?days=14").andExpect(status().isOk()));

		// the cache write is acknowledged before the response returns, so no waiting is needed
		assertThat(redis.keys("ims:analytics::*")).containsExactly("ims:analytics::14");
		assertThat(redis.getExpire("ims:analytics::14")).isBetween(1L, 30L);

		JsonNode second = json(get(agent, "/api/analytics/summary?days=14").andExpect(status().isOk()));
		assertThat(second).isEqualTo(first); // identical generatedAt: served from Redis, not recomputed

		JsonNode otherWindow = json(get(agent, "/api/analytics/summary?days=15").andExpect(status().isOk()));
		assertThat(otherWindow.get("windowDays").asInt()).isEqualTo(15);
		assertThat(otherWindow.get("dailyVolume")).hasSize(15);
		assertThat(redis.keys("ims:analytics::*")).containsExactlyInAnyOrder("ims:analytics::14", "ims:analytics::15");

		caches.getCache(AnalyticsService.CACHE).invalidate();
		assertThat(redis.keys("ims:analytics::*")).isEmpty();
		JsonNode recomputed = json(get(agent, "/api/analytics/summary?days=14").andExpect(status().isOk()));
		assertThat(Instant.parse(recomputed.get("generatedAt").asString()))
				.isAfterOrEqualTo(Instant.parse(first.get("generatedAt").asString()));
	}

	@Test
	void windowSizeIsValidated() throws Exception {
		Actor agent = newActor(Role.AGENT);
		for (String bad : List.of("0", "-1", "366", "1000")) {
			get(agent, "/api/analytics/summary?days=" + bad)
					.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
					.andExpect(jsonPath("$.errors[0].field").value("days"));
		}
		get(agent, "/api/analytics/summary?days=abc").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("BAD_REQUEST"));
		assertThat(fresh(agent, 1).get("dailyVolume")).hasSize(1);
		assertThat(fresh(agent, 365).get("dailyVolume")).hasSize(365);
	}

	@Test
	void onlyStaffMayReadIt() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		get(requester, "/api/analytics/summary").andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
		// authorization is decided before validation: a requester never learns anything, not even about the parameter
		get(requester, "/api/analytics/summary?days=0").andExpect(status().isForbidden());
		getAnon("/api/analytics/summary").andExpect(status().isUnauthorized());
		get(newActor(Role.AGENT), "/api/analytics/summary").andExpect(status().isOk());
		get(newActor(Role.ADMIN), "/api/analytics/summary").andExpect(status().isOk());
	}
}
