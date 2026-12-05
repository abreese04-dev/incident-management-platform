package com.ims.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import com.ims.TestcontainersConfiguration;
import com.ims.incident.Category;
import com.ims.incident.Priority;
import com.ims.user.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One shared Spring context (and one Postgres + Redis pair) for all integration tests. Tests isolate themselves by
 * creating their own users and incidents with unique values instead of cleaning the database.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"spring.jpa.properties.hibernate.generate_statistics=true",
		// tests call SlaScanner.scan() themselves; a background scan would race their assertions
		"ims.sla.scanner-enabled=false" })
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@RecordApplicationEvents
public abstract class AbstractIntegrationTest {

	public static final String PASSWORD = "Passw0rd!";

	/** A logged-in test user. */
	public record Actor(long id, String email, Role role, String token) {
	}

	/** The real HTTP/WebSocket port (the context starts a server; MockMvc is used for REST calls). */
	@LocalServerPort
	protected int port;
	@Autowired
	protected MockMvc mvc;
	@Autowired
	protected JsonMapper json;
	@Autowired
	protected JdbcTemplate jdbc;
	@Autowired
	protected PasswordEncoder encoder;
	@Autowired
	protected ApplicationEvents applicationEvents;

	private static volatile String passwordHash;

	protected static String uid() {
		return UUID.randomUUID().toString().substring(0, 8);
	}

	// ------------------------------------------------------------------ users

	/** Inserts a user directly (bypassing the API) and returns its id; the password is {@link #PASSWORD}. */
	protected long insertUser(String email, Role role, boolean active) {
		return jdbc.queryForObject("""
				insert into users (email, password_hash, full_name, role, active)
				values (?, ?, ?, ?, ?) returning id""", Long.class, email, hash(), "Test " + role + " " + uid(), role.name(),
				active);
	}

	protected Actor newActor(Role role) {
		String email = role.name().toLowerCase() + "-" + uid() + "@test.dev";
		long id = insertUser(email, role, true);
		return new Actor(id, email, role, loginToken(email, PASSWORD));
	}

	protected String loginToken(String email, String password) {
		try {
			return json(postAnon("/api/auth/login", Map.of("email", email, "password", password))).get("accessToken")
					.asString();
		}
		catch (Exception e) {
			throw new IllegalStateException("login failed for " + email, e);
		}
	}

	private String hash() {
		String h = passwordHash;
		if (h == null) {
			h = encoder.encode(PASSWORD);
			passwordHash = h;
		}
		return h;
	}

	// ------------------------------------------------------------------ http helpers

	/** The url is taken as already encoded (a URI, not a template), so tests control percent-encoding themselves. */
	protected ResultActions get(Actor actor, String url) throws Exception {
		return mvc.perform(auth(MockMvcRequestBuilders.get(URI.create(url)), actor.token()));
	}

	protected ResultActions getAnon(String url) throws Exception {
		return mvc.perform(MockMvcRequestBuilders.get(URI.create(url)));
	}

	protected ResultActions post(Actor actor, String url, Object body) throws Exception {
		return mvc.perform(withBody(auth(MockMvcRequestBuilders.post(url), actor.token()), body));
	}

	protected ResultActions postAnon(String url, Object body) throws Exception {
		return mvc.perform(withBody(MockMvcRequestBuilders.post(url), body));
	}

	protected ResultActions patch(Actor actor, String url, Object body) throws Exception {
		return mvc.perform(withBody(auth(MockMvcRequestBuilders.patch(url), actor.token()), body));
	}

	protected ResultActions put(Actor actor, String url, Object body) throws Exception {
		return mvc.perform(withBody(auth(MockMvcRequestBuilders.put(url), actor.token()), body));
	}

	protected static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder b, String token) {
		return token == null ? b : b.header("Authorization", "Bearer " + token);
	}

	protected MockHttpServletRequestBuilder withBody(MockHttpServletRequestBuilder b, Object body) {
		String payload = body instanceof String s ? s : json.writeValueAsString(body);
		return b.contentType(MediaType.APPLICATION_JSON).content(payload);
	}

	protected JsonNode json(ResultActions result) throws Exception {
		return json.readTree(result.andReturn().getResponse().getContentAsString());
	}

	protected static List<JsonNode> items(JsonNode array) {
		List<JsonNode> list = new ArrayList<>();
		array.forEach(list::add);
		return list;
	}

	/** Titles of a page response's content, in order. */
	protected static List<String> titles(JsonNode page) {
		return items(page.get("content")).stream().map(n -> n.get("title").asString()).toList();
	}

	private static void expectStatus(ResultActions r, int expected) throws Exception {
		assertThat(r.andReturn().getResponse().getStatus()).as(r.andReturn().getResponse().getContentAsString())
				.isEqualTo(expected);
	}

	// ------------------------------------------------------------------ domain helpers

	protected JsonNode createIncident(Actor reporter, String title, Priority priority, Category category) throws Exception {
		ResultActions r = post(reporter, "/api/incidents", Map.of("title", title, "description", "Description of " + title,
				"priority", priority.name(), "category", category.name()));
		expectStatus(r, 201);
		return json(r);
	}

	protected JsonNode createIncident(Actor reporter) throws Exception {
		return createIncident(reporter, "Incident " + uid(), Priority.P3, Category.SOFTWARE);
	}

	protected JsonNode getIncident(Actor actor, long id) throws Exception {
		return json(get(actor, "/api/incidents/" + id));
	}

	protected JsonNode assign(Actor by, JsonNode incident, Actor assignee) throws Exception {
		ResultActions r = post(by, "/api/incidents/" + incident.get("id").asLong() + "/assign",
				Map.of("version", incident.get("version").asLong(), "assigneeId", assignee.id()));
		expectStatus(r, 200);
		return json(r);
	}

	protected JsonNode transition(Actor by, JsonNode incident, String target, String note) throws Exception {
		Map<String, Object> body = new HashMap<>();
		body.put("version", incident.get("version").asLong());
		body.put("targetStatus", target);
		if (note != null) {
			body.put("resolutionNote", note);
		}
		ResultActions r = post(by, "/api/incidents/" + incident.get("id").asLong() + "/transition", body);
		expectStatus(r, 200);
		return json(r);
	}

	protected int auditCount(String action, long incidentId) {
		return jdbc.queryForObject(
				"select count(*) from audit_events where action = ? and entity_type = 'INCIDENT' and entity_id = ?",
				Integer.class, action, incidentId);
	}
}
