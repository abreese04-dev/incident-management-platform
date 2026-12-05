package com.ims.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import com.ims.TestcontainersConfiguration;

import tools.jackson.databind.json.JsonMapper;

/** Own Spring context and own containers: the demo profile must start against an empty database. */
@SpringBootTest(properties = "ims.sla.scanner-enabled=false")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("demo")
class DemoDataSeederIT {

	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	MockMvc mvc;
	@Autowired
	JsonMapper json;
	@Autowired
	DemoDataSeeder seeder;

	private int count(String sql, Object... args) {
		return jdbc.queryForObject(sql, Integer.class, args);
	}

	@Test
	void seedsTheDocumentedUsersAndAboutTwoHundredFiftyIncidents() {
		assertThat(count("select count(*) from users")).isEqualTo(6);
		List<String> rows = jdbc.queryForList("select email || '|' || full_name || '|' || role from users order by id", String.class);
		assertThat(rows).containsExactly(
				"admin@ims.dev|Ada Admin|ADMIN",
				"alex.agent@ims.dev|Alex Rivera|AGENT",
				"sam.agent@ims.dev|Sam Chen|AGENT",
				"jordan.agent@ims.dev|Jordan Patel|AGENT",
				"riley@ims.dev|Riley Brooks|REQUESTER",
				"morgan@ims.dev|Morgan Lee|REQUESTER");
		// "id <= 250": another test in this class creates one more incident through the API
		assertThat(count("select count(*) from incidents where id <= 250")).isEqualTo(250);
		assertThat(count("select count(*) from incident_comments")).isPositive();
		assertThat(count("select count(*) from audit_events")).isGreaterThan(250);
	}

	@Test
	void timestampsAreInternallyConsistent() {
		assertThat(count("select count(*) from incidents where first_response_at <= created_at")).isZero();
		assertThat(count("select count(*) from incidents where resolved_at <= first_response_at")).isZero();
		assertThat(count("select count(*) from incidents where closed_at < resolved_at")).isZero();
		assertThat(count("select count(*) from incidents where closed_at <= created_at")).isZero();
		assertThat(count("select count(*) from incidents where created_at > now()")).isZero();
		assertThat(count("select count(*) from incidents where coalesce(closed_at, resolved_at, first_response_at, created_at) > now()")).isZero();
		assertThat(count("select count(*) from incidents where updated_at < created_at or updated_at > now()")).isZero();
		assertThat(count("select count(*) from incidents where created_at < now() - interval '31 days'")).isZero();
		assertThat(count("select count(*) from incidents where response_due_at <= created_at or resolution_due_at < response_due_at")).isZero();
	}

	@Test
	void dueDatesComeFromThePolicyOfTheCurrentPriority() {
		assertThat(count("""
				select count(*) from incidents i join sla_policies p on p.priority = i.priority
				where i.resolution_due_at <> i.created_at + make_interval(mins => p.resolution_minutes)
				   or i.response_due_at <> i.created_at + make_interval(mins => p.response_minutes)""")).isZero();
	}

	@Test
	void statusesMatchTheirTimestampsAndAssignees() {
		assertThat(count("select count(*) from incidents where status in ('RESOLVED') and (resolved_at is null or resolution_note is null or closed_at is not null)")).isZero();
		assertThat(count("select count(*) from incidents where status = 'CLOSED' and closed_at is null")).isZero();
		assertThat(count("select count(*) from incidents where status in ('OPEN','IN_PROGRESS','ON_HOLD') and (resolved_at is not null or closed_at is not null)")).isZero();
		assertThat(count("select count(*) from incidents where status in ('IN_PROGRESS','ON_HOLD','RESOLVED') and (assignee_id is null or first_response_at is null)")).isZero();
		assertThat(count("select count(*) from incidents where assignee_id is not null and assignee_id not in (select id from users where role in ('ADMIN','AGENT'))")).isZero();
	}

	@Test
	void theDataSetIsRealisticallyMixed() {
		for (String status : List.of("OPEN", "IN_PROGRESS", "ON_HOLD", "RESOLVED", "CLOSED")) {
			assertThat(count("select count(*) from incidents where status = ?", status)).as(status).isPositive();
		}
		for (String priority : List.of("P1", "P2", "P3", "P4")) {
			assertThat(count("select count(*) from incidents where priority = ?", priority)).as(priority).isPositive();
		}
		for (String category : List.of("NETWORK", "HARDWARE", "SOFTWARE", "ACCESS", "SECURITY", "OTHER")) {
			assertThat(count("select count(*) from incidents where category = ?", category)).as(category).isPositive();
		}
		assertThat(count("select count(*) from incidents where sla_breached")).isPositive();
		assertThat(count("select count(*) from incidents where not sla_breached and status in ('RESOLVED','CLOSED')")).isPositive();
		assertThat(count("select count(*) from incidents where escalation_level > 0")).isPositive();
		assertThat(count("select count(*) from incidents where status in ('OPEN','IN_PROGRESS','ON_HOLD') and assignee_id is null")).isPositive();
		assertThat(count("select count(*) from incident_comments where internal")).isPositive();
		assertThat(count("select count(distinct created_at::date) from incidents")).isGreaterThan(20);
	}

	@Test
	void breachedFlagAgreesWithTheDueDates() {
		assertThat(count("""
				select count(*) from incidents
				where status in ('OPEN','IN_PROGRESS','ON_HOLD') and sla_breached <> (now() > resolution_due_at)""")).isZero();
		assertThat(count("""
				select count(*) from incidents
				where status in ('RESOLVED','CLOSED') and sla_breached <> (coalesce(resolved_at, closed_at) > resolution_due_at)""")).isZero();
	}

	@Test
	void commentsAndAuditRowsReferenceRealIncidentsAndRespectFirstResponse() {
		assertThat(count("select count(*) from incident_comments c join incidents i on i.id = c.incident_id where c.created_at <= i.created_at")).isZero();
		// a public comment by staff (not the reporter) never precedes the recorded first response
		assertThat(count("""
				select count(*) from incident_comments c
				join incidents i on i.id = c.incident_id
				join users u on u.id = c.author_id
				where not c.internal and u.role in ('ADMIN','AGENT') and c.author_id <> i.reporter_id
				  and (i.first_response_at is null or c.created_at < i.first_response_at)""")).isZero();
		assertThat(count("select count(*) from audit_events where entity_type = 'INCIDENT' and entity_id not in (select id from incidents)")).isZero();
		assertThat(count("select count(*) from audit_events where action = 'INCIDENT_CREATED' and entity_id <= 250")).isEqualTo(250);
	}

	@Test
	void demoUsersCanLogInWithTheDocumentedPassword() throws Exception {
		for (String email : List.of("admin@ims.dev", "alex.agent@ims.dev", "riley@ims.dev")) {
			mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
					.content(json.writeValueAsString(Map.of("email", email, "password", "Demo123!"))))
					.andExpect(status().isOk());
		}
		String token = json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"admin@ims.dev\",\"password\":\"Demo123!\"}")).andReturn().getResponse().getContentAsString())
				.get("accessToken").asString();
		mvc.perform(get("/api/incidents?size=5").header("Authorization", "Bearer " + token))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(org.hamcrest.Matchers.greaterThanOrEqualTo(250)));
		mvc.perform(get("/api/incidents?breached=true&size=1").header("Authorization", "Bearer " + token))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").isNumber());
	}

	private String login(String email) throws Exception {
		return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(Map.of("email", email, "password", "Demo123!")))).andReturn().getResponse()
				.getContentAsString()).get("accessToken").asString();
	}

	private org.springframework.test.web.servlet.ResultActions patchUser(String token, long id, String body) throws Exception {
		return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/users/" + id)
				.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON).content(body));
	}

	@Test
	void theSeededAccountsAreProtectedFromModificationInTheDemoProfile() throws Exception {
		String admin = login("admin@ims.dev");
		for (String email : List.of("admin@ims.dev", "alex.agent@ims.dev", "sam.agent@ims.dev", "jordan.agent@ims.dev",
				"riley@ims.dev", "morgan@ims.dev")) {
			long id = jdbc.queryForObject("select id from users where email = ?", Long.class, email);
			patchUser(admin, id, "{\"fullName\":\"Defaced\"}").andExpect(status().isUnprocessableContent())
					.andExpect(jsonPath("$.code").value("BUSINESS_RULE"))
					.andExpect(jsonPath("$.detail").value("Demo accounts cannot be modified."));
			patchUser(admin, id, "{\"active\":false}").andExpect(status().isUnprocessableContent());
			patchUser(admin, id, "{\"role\":\"REQUESTER\"}").andExpect(status().isUnprocessableContent());
		}
		assertThat(count("select count(*) from users where full_name = 'Defaced' or not active")).isZero();
		assertThat(count("select count(*) from users where email = 'admin@ims.dev' and role = 'ADMIN'")).isEqualTo(1);
	}


	@Test
	void seedingTwiceDoesNothing() {
		int incidents = count("select count(*) from incidents");
		int audit = count("select count(*) from audit_events");
		seeder.run(null);
		assertThat(count("select count(*) from users")).isEqualTo(6);
		assertThat(count("select count(*) from incidents")).isEqualTo(incidents);
		assertThat(count("select count(*) from audit_events")).isEqualTo(audit);
	}

	@Test
	void newIncidentsCanBeCreatedAfterSeedingBecauseSequencesWereAdvanced() throws Exception {
		String token = json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"riley@ims.dev\",\"password\":\"Demo123!\"}")).andReturn().getResponse().getContentAsString())
				.get("accessToken").asString();
		mvc.perform(post("/api/incidents").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
				.content("{\"title\":\"Fresh after seed\",\"description\":\"d\",\"priority\":\"P3\",\"category\":\"OTHER\"}"))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.id").value(org.hamcrest.Matchers.greaterThan(250)));
	}
}
