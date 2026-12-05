package com.ims.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import com.ims.support.AbstractIntegrationTest;

import tools.jackson.databind.JsonNode;

class UserAdminIT extends AbstractIntegrationTest {

	private ResultActions createUser(Actor admin, String email, String fullName, Role role) throws Exception {
		return post(admin, "/api/users", Map.of("email", email, "password", PASSWORD, "fullName", fullName, "role", role.name()));
	}

	@Test
	void adminCreatesUsersWhoCanLogInAndTheCreationIsAudited() throws Exception {
		Actor admin = newActor(Role.ADMIN);
		String email = "  Created-" + uid() + "@Test.DEV ";
		ResultActions r = createUser(admin, email, "Created Agent", Role.AGENT);
		r.andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("AGENT"))
				.andExpect(jsonPath("$.email").value(email.trim().toLowerCase()))
				.andExpect(jsonPath("$.active").value(true));
		long id = json(r).get("id").asLong();

		assertThat(loginToken(email.trim().toLowerCase(), PASSWORD)).isNotBlank();
		assertThat(jdbc.queryForObject("select count(*) from audit_events where action = 'USER_CREATED' and entity_type = 'USER' and entity_id = ? and actor_id = ?",
				Integer.class, id, admin.id())).isEqualTo(1);
	}

	@Test
	void duplicateEmailsAreRejectedRegardlessOfCase() throws Exception {
		Actor admin = newActor(Role.ADMIN);
		String email = "dup-" + uid() + "@test.dev";
		createUser(admin, email, "First", Role.REQUESTER).andExpect(status().isCreated());
		createUser(admin, email.toUpperCase(), "Second", Role.REQUESTER)
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
	}

	@Test
	void creationIsValidated() throws Exception {
		Actor admin = newActor(Role.ADMIN);
		post(admin, "/api/users", Map.of("email", "bad", "password", "x", "fullName", ""))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.errors.length()").value(4)); // email, password, fullName, role
		post(admin, "/api/users", "{\"email\":\"a-" + uid() + "@test.dev\",\"password\":\"" + PASSWORD
				+ "\",\"fullName\":\"A\",\"role\":\"SUPERUSER\"}")
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"));
	}

	@Test
	void adminCanChangeNameRoleAndActiveFlagAndEachChangeIsAudited() throws Exception {
		Actor admin = newActor(Role.ADMIN);
		Actor target = newActor(Role.REQUESTER);

		patch(admin, "/api/users/" + target.id(), Map.of("fullName", "  Renamed Person ", "role", "AGENT"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.fullName").value("Renamed Person"))
				.andExpect(jsonPath("$.role").value("AGENT"))
				.andExpect(jsonPath("$.active").value(true));
		patch(admin, "/api/users/" + target.id(), Map.of("active", false))
				.andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));

		JsonNode audit = json(get(admin, "/api/audit?entityType=USER&action=USER_UPDATED&entityId=" + target.id()));
		assertThat(audit.get("totalElements").asLong()).isEqualTo(2);
		JsonNode newest = items(audit.get("content")).get(0).get("details").get("changes");
		assertThat(newest.get("active").get(0).asBoolean()).isTrue();
		assertThat(newest.get("active").get(1).asBoolean()).isFalse();

		// a patch that changes nothing writes no audit row
		patch(admin, "/api/users/" + target.id(), Map.of("active", false)).andExpect(status().isOk());
		assertThat(json(get(admin, "/api/audit?entityType=USER&action=USER_UPDATED&entityId=" + target.id())).get("totalElements").asLong())
				.isEqualTo(2);
	}

	@Test
	void anAdminCannotDemoteOrDeactivateThemselves() throws Exception {
		Actor admin = newActor(Role.ADMIN);
		String self = "/api/users/" + admin.id();

		patch(admin, self, Map.of("role", "AGENT")).andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath("$.code").value("BUSINESS_RULE"));
		patch(admin, self, Map.of("role", "REQUESTER")).andExpect(status().isUnprocessableContent());
		patch(admin, self, Map.of("active", false)).andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath("$.code").value("BUSINESS_RULE"));
		assertThat(jdbc.queryForObject("select role || active from users where id = ?", String.class, admin.id())).isEqualTo("ADMINtrue");

		// ANY self-change of role or active is refused, including the "restoring" direction and no-op echoes
		patch(admin, self, Map.of("role", "ADMIN")).andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath("$.code").value("BUSINESS_RULE"));
		patch(admin, self, Map.of("active", true)).andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath("$.code").value("BUSINESS_RULE"));
		patch(admin, self, Map.of("fullName", "Sneaky", "role", "ADMIN", "active", true)).andExpect(status().isUnprocessableContent());
		assertThat(jdbc.queryForObject("select full_name from users where id = ?", String.class, admin.id())).startsWith("Test ADMIN");

		// the display name may still be changed
		patch(admin, self, Map.of("fullName", "Still Admin")).andExpect(status().isOk()).andExpect(jsonPath("$.fullName").value("Still Admin"));
		// and admins can still be managed by another admin
		Actor other = newActor(Role.ADMIN);
		patch(other, self, Map.of("role", "AGENT")).andExpect(status().isOk()).andExpect(jsonPath("$.role").value("AGENT"));
	}

	@Test
	void aDeactivatedAdminWithAStillValidTokenCannotRestoreThemselvesOrDoAdminWork() throws Exception {
		Actor victim = newActor(Role.ADMIN); // holds a valid 15 minute ADMIN token
		Actor other = newActor(Role.ADMIN);
		patch(other, "/api/users/" + victim.id(), Map.of("active", false)).andExpect(status().isOk());

		patch(victim, "/api/users/" + victim.id(), Map.of("active", true)).andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		patch(victim, "/api/users/" + other.id(), Map.of("fullName", "Hijack")).andExpect(status().isForbidden());
		createUser(victim, "ghost-" + uid() + "@test.dev", "Ghost", Role.ADMIN).andExpect(status().isForbidden());
		put(victim, "/api/sla-policies/P4", Map.of("responseMinutes", 30, "resolutionMinutes", 600)).andExpect(status().isForbidden());

		assertThat(jdbc.queryForObject("select active from users where id = ?", Boolean.class, victim.id())).isFalse();
		assertThat(jdbc.queryForObject("select full_name from users where id = ?", String.class, other.id())).startsWith("Test ADMIN");
	}

	@Test
	void aDemotedAdminWithAStillValidTokenCannotRestoreTheirRole() throws Exception {
		Actor victim = newActor(Role.ADMIN);
		Actor other = newActor(Role.ADMIN);
		patch(other, "/api/users/" + victim.id(), Map.of("role", "AGENT")).andExpect(status().isOk());

		patch(victim, "/api/users/" + victim.id(), Map.of("role", "ADMIN")).andExpect(status().isForbidden());
		patch(victim, "/api/users/" + other.id(), Map.of("role", "REQUESTER")).andExpect(status().isForbidden());
		createUser(victim, "ghost-" + uid() + "@test.dev", "Ghost", Role.ADMIN).andExpect(status().isForbidden());
		put(victim, "/api/sla-policies/P4", Map.of("responseMinutes", 30, "resolutionMinutes", 600)).andExpect(status().isForbidden());

		assertThat(jdbc.queryForObject("select role from users where id = ?", String.class, victim.id())).isEqualTo("AGENT");
		assertThat(jdbc.queryForObject("select role from users where id = ?", String.class, other.id())).isEqualTo("ADMIN");
	}

	@Test
	void userCreationLimitsThePasswordToSeventyTwoUtf8Bytes() throws Exception {
		Actor admin = newActor(Role.ADMIN);
		post(admin, "/api/users", Map.of("email", "bytes-" + uid() + "@test.dev", "password", "é".repeat(40),
				"fullName", "Bytes", "role", "AGENT"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.errors[0].field").value("password"));
	}

	@Test
	void deactivatingAUserBlocksLoginAndRevokesTheirRefreshTokens() throws Exception {
		Actor admin = newActor(Role.ADMIN);
		Actor target = newActor(Role.AGENT);
		postAnon("/api/auth/login", Map.of("email", target.email(), "password", PASSWORD)).andExpect(status().isOk());
		assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id = ? and revoked_at is null", Integer.class, target.id()))
				.isPositive();

		patch(admin, "/api/users/" + target.id(), Map.of("active", false)).andExpect(status().isOk());

		assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id = ? and revoked_at is null", Integer.class, target.id()))
				.isZero();
		postAnon("/api/auth/login", Map.of("email", target.email(), "password", PASSWORD)).andExpect(status().isUnauthorized());
	}

	@Test
	void patchingAnUnknownUserIs404() throws Exception {
		patch(newActor(Role.ADMIN), "/api/users/" + Long.MAX_VALUE, Map.of("active", false)).andExpect(status().isNotFound());
	}

	@Test
	void listFiltersByRoleSearchTextAndActiveFlag() throws Exception {
		Actor admin = newActor(Role.ADMIN);
		String t = "lst" + uid();
		createUser(admin, "alpha." + t + "@test.dev", "Alpha " + t, Role.AGENT).andExpect(status().isCreated());
		createUser(admin, "beta." + t + "@test.dev", "Beta " + t, Role.REQUESTER).andExpect(status().isCreated());
		long gone = json(createUser(admin, "gamma." + t + "@test.dev", "Gamma " + t, Role.AGENT)).get("id").asLong();
		patch(admin, "/api/users/" + gone, Map.of("active", false)).andExpect(status().isOk());

		assertThat(emails(json(get(admin, "/api/users?q=" + t.toUpperCase())))).hasSize(3);
		assertThat(emails(json(get(admin, "/api/users?q=" + t + "&role=AGENT")))).containsExactlyInAnyOrder(
				"alpha." + t + "@test.dev", "gamma." + t + "@test.dev");
		assertThat(emails(json(get(admin, "/api/users?q=" + t + "&role=AGENT&active=true")))).containsExactly("alpha." + t + "@test.dev");
		assertThat(emails(json(get(admin, "/api/users?q=" + t + "&active=false")))).containsExactly("gamma." + t + "@test.dev");
		assertThat(emails(json(get(admin, "/api/users?q=" + t + "&role=ADMIN")))).isEmpty();
		// a % in the query is a literal character, not "match everything"
		assertThat(emails(json(get(admin, "/api/users?q=" + t + "%25")))).isEmpty();
	}

	@Test
	void listIsPagedSortedAndAvailableToAgents() throws Exception {
		Actor admin = newActor(Role.ADMIN);
		Actor agent = newActor(Role.AGENT);
		String t = "pag" + uid();
		for (String n : List.of("Charlie", "Alice", "Bob")) {
			createUser(admin, n.toLowerCase() + "." + t + "@test.dev", n + " " + t, Role.REQUESTER).andExpect(status().isCreated());
		}
		JsonNode page = json(get(agent, "/api/users?q=" + t + "&size=2").andExpect(status().isOk()));
		assertThat(page.get("totalElements").asLong()).isEqualTo(3);
		assertThat(page.get("totalPages").asInt()).isEqualTo(2);
		assertThat(items(page.get("content")).stream().map(n -> n.get("fullName").asString()).toList())
				.containsExactly("Alice " + t, "Bob " + t); // default sort: full name

		JsonNode desc = json(get(agent, "/api/users?q=" + t + "&sort=fullName,desc"));
		assertThat(items(desc.get("content")).get(0).get("fullName").asString()).isEqualTo("Charlie " + t);
		get(agent, "/api/users?sort=passwordHash,asc").andExpect(status().isBadRequest());
		assertThat(page.get("content").get(0).has("passwordHash")).isFalse();
	}

	private static List<String> emails(JsonNode page) {
		return items(page.get("content")).stream().map(n -> n.get("email").asString()).toList();
	}
}
