package com.ims.sla;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.ims.incident.Category;
import com.ims.incident.Priority;
import com.ims.support.AbstractIntegrationTest;
import com.ims.user.Role;

import tools.jackson.databind.JsonNode;

class SlaPolicyIT extends AbstractIntegrationTest {

	@Autowired
	StringRedisTemplate redis;

	private Set<String> cacheKeys() {
		return redis.keys("ims:slaPolicies*");
	}

	private JsonNode p4(Actor staff) throws Exception {
		return items(json(get(staff, "/api/sla-policies"))).get(3);
	}

	@Test
	void listsAllFourPoliciesInPriorityOrder() throws Exception {
		Actor agent = newActor(Role.AGENT);
		JsonNode policies = json(get(agent, "/api/sla-policies").andExpect(status().isOk()));
		assertThat(items(policies).stream().map(p -> p.get("priority").asString()).toList()).containsExactly("P1", "P2", "P3", "P4");
		for (JsonNode p : items(policies)) {
			assertThat(p.propertyNames()).containsExactlyInAnyOrder("priority", "responseMinutes", "resolutionMinutes");
			assertThat(p.get("resolutionMinutes").asInt()).isGreaterThanOrEqualTo(p.get("responseMinutes").asInt());
		}
	}

	@Test
	void policiesAreCachedInRedisUnderThePrefixWithATtlAndServedFromTheCache() throws Exception {
		Actor agent = newActor(Role.AGENT);
		JsonNode first = json(get(agent, "/api/sla-policies"));

		Set<String> keys = cacheKeys(); // the put is acknowledged before the response returns: no polling needed
		assertThat(keys).isNotEmpty();
		String key = keys.iterator().next();
		assertThat(key).startsWith("ims:slaPolicies");
		assertThat(redis.getExpire(key)).isBetween(1L, 600L);
		assertThat(redis.opsForValue().get(key)).contains("responseMinutes");

		// a second read is served by the cached JSON and is identical
		assertThat(json(get(agent, "/api/sla-policies"))).isEqualTo(first);
	}

	@Test
	void adminUpdateAppliesToNewIncidentsEvictsTheCacheAndIsAudited() throws Exception {
		Actor admin = newActor(Role.ADMIN);
		Actor requester = newActor(Role.REQUESTER);
		JsonNode before = p4(admin);
		int oldResponse = before.get("responseMinutes").asInt();
		int oldResolution = before.get("resolutionMinutes").asInt();
		get(admin, "/api/sla-policies"); // make sure it is cached
		assertThat(cacheKeys()).isNotEmpty();

		try {
			put(admin, "/api/sla-policies/P4", Map.of("responseMinutes", 30, "resolutionMinutes", 600))
					.andExpect(status().isOk())
					.andExpect(jsonPath("$.priority").value("P4"))
					.andExpect(jsonPath("$.responseMinutes").value(30))
					.andExpect(jsonPath("$.resolutionMinutes").value(600));
			// no waiting: the eviction runs after the commit but is acknowledged by Redis before the response returns
			// (see CommitAwareCache and docs/lessons-learned.md)
			assertThat(cacheKeys()).as("evicted by the update").isEmpty();

			JsonNode reread = p4(admin);
			assertThat(reread.get("responseMinutes").asInt()).isEqualTo(30);
			assertThat(reread.get("resolutionMinutes").asInt()).isEqualTo(600);

			JsonNode incident = createIncident(requester, "New SLA " + uid(), Priority.P4, Category.OTHER);
			assertThat(Duration.between(Instant.parse(incident.get("createdAt").asString()),
					Instant.parse(incident.get("resolutionDueAt").asString()))).isEqualTo(Duration.ofMinutes(600));

			JsonNode audit = json(get(admin, "/api/audit?entityType=SLA_POLICY&entityId=4&actorId=" + admin.id()));
			assertThat(audit.get("totalElements").asLong()).isEqualTo(1);
			JsonNode details = items(audit.get("content")).get(0).get("details");
			assertThat(items(details.get("responseMinutes")).stream().map(JsonNode::asInt).toList()).containsExactly(oldResponse, 30);
			assertThat(items(details.get("resolutionMinutes")).stream().map(JsonNode::asInt).toList()).containsExactly(oldResolution, 600);
			assertThat(items(audit.get("content")).get(0).get("action").asString()).isEqualTo("SLA_POLICY_UPDATED");
		}
		finally {
			put(admin, "/api/sla-policies/P4", Map.of("responseMinutes", oldResponse, "resolutionMinutes", oldResolution))
					.andExpect(status().isOk());
		}
		assertThat(p4(admin).get("resolutionMinutes").asInt()).isEqualTo(oldResolution);
	}

	@Test
	void updateIsValidated() throws Exception {
		Actor admin = newActor(Role.ADMIN);
		put(admin, "/api/sla-policies/P1", Map.of("responseMinutes", 0, "resolutionMinutes", 60))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.errors[0].field").value("responseMinutes"));
		put(admin, "/api/sla-policies/P1", "{\"responseMinutes\":10}")
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("resolutionMinutes"));
		put(admin, "/api/sla-policies/P1", Map.of("responseMinutes", 120, "resolutionMinutes", 60))
				.andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("BUSINESS_RULE"));
		put(admin, "/api/sla-policies/P9", Map.of("responseMinutes", 5, "resolutionMinutes", 60))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"));
	}

	@Test
	void valuesAreBoundedToSaneLimits() throws Exception {
		Actor admin = newActor(Role.ADMIN);
		String before = p4(admin).toString();

		// response: 1..10080 minutes, resolution: 1..43200 minutes
		put(admin, "/api/sla-policies/P4", Map.of("responseMinutes", 10_081, "resolutionMinutes", 43_200))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.errors[0].field").value("responseMinutes"));
		put(admin, "/api/sla-policies/P4", Map.of("responseMinutes", 60, "resolutionMinutes", 43_201))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("resolutionMinutes"));
		put(admin, "/api/sla-policies/P4", Map.of("responseMinutes", 60, "resolutionMinutes", 5_000_000))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("resolutionMinutes"));
		put(admin, "/api/sla-policies/P4", Map.of("responseMinutes", -5, "resolutionMinutes", 60))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("responseMinutes"));
		assertThat(p4(admin).toString()).isEqualTo(before);

		// the bounds themselves are accepted (the policy is restored afterwards)
		JsonNode original = p4(admin);
		try {
			put(admin, "/api/sla-policies/P4", Map.of("responseMinutes", 10_080, "resolutionMinutes", 43_200)).andExpect(status().isOk());
			put(admin, "/api/sla-policies/P4", Map.of("responseMinutes", 1, "resolutionMinutes", 1)).andExpect(status().isOk());
		}
		finally {
			put(admin, "/api/sla-policies/P4", Map.of("responseMinutes", original.get("responseMinutes").asInt(),
					"resolutionMinutes", original.get("resolutionMinutes").asInt())).andExpect(status().isOk());
		}
	}
}
