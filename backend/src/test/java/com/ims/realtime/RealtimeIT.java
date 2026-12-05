package com.ims.realtime;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import javax.crypto.spec.SecretKeySpec;

import io.micrometer.core.instrument.MeterRegistry;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import com.nimbusds.jose.jwk.source.ImmutableSecret;

import com.ims.incident.Category;
import com.ims.incident.Priority;
import com.ims.incident.event.IncidentDomainEvent;
import com.ims.sla.SlaScanner;
import com.ims.support.AbstractIntegrationTest;
import com.ims.support.StompTestClient;
import com.ims.support.StompTestClient.Feed;
import com.ims.user.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * STOMP over a real WebSocket against the running application (random port, real Postgres and Redis). Waiting is
 * always {@code BlockingQueue.poll(timeout)} on what the client received, never a sleep.
 */
class RealtimeIT extends AbstractIntegrationTest {

	@Autowired
	SimpMessagingTemplate messaging;
	@Autowired
	StringRedisTemplate redis;
	@Autowired
	RollbackProbe rollbackProbe;
	@Autowired
	SlaScanner scanner;
	@Autowired
	JwtEncoder jwtEncoder;
	@Autowired
	MeterRegistry meters;
	@Autowired
	RedisConnectionFactory redisConnectionFactory;

	private final List<StompTestClient> open = new ArrayList<>();

	@AfterEach
	void closeClients() {
		open.forEach(StompTestClient::close);
		open.clear();
	}

	// ------------------------------------------------------------------ helpers

	private StompTestClient connect(Actor actor) {
		StompTestClient client = StompTestClient.connectWithToken(port, actor.token(), json);
		open.add(client);
		return client;
	}

	private StompTestClient connectRaw(String authorizationHeader) {
		StompTestClient client = StompTestClient.connect(port, authorizationHeader, json);
		open.add(client);
		return client;
	}

	private Feed incidentFeed(StompTestClient client) throws Exception {
		return client.subscribe("/topic/incidents",
				() -> messaging.convertAndSend("/topic/incidents", StompTestClient.probe()));
	}

	private Feed notificationFeed(StompTestClient client, Actor owner) throws Exception {
		return client.subscribe("/user/queue/notifications", () -> messaging.convertAndSendToUser(
				String.valueOf(owner.id()), "/queue/notifications", StompTestClient.probe()));
	}

	private static Predicate<JsonNode> forIncident(long incidentId) {
		return m -> m.has("incidentId") && m.get("incidentId").asLong() == incidentId;
	}

	private static void assertRejected(StompTestClient client, String errorContains) throws Exception {
		assertThat(client.errorFrames.poll(StompTestClient.TIMEOUT.toSeconds(), TimeUnit.SECONDS))
				.as("ERROR frame").contains(errorContains);
		assertThat(client.closed.poll(StompTestClient.TIMEOUT.toSeconds(), TimeUnit.SECONDS))
				.as("the server closes the WebSocket after the ERROR frame").isNotNull();
	}

	private static void assertNothingMore(Feed feed) throws Exception {
		assertThat(feed.messages.poll(300, TimeUnit.MILLISECONDS)).as("no further message").isNull();
	}

	private String expiredToken() {
		Instant now = Instant.now();
		JwtClaimsSet claims = JwtClaimsSet.builder().subject("1").issuedAt(now.minusSeconds(7200))
				.expiresAt(now.minusSeconds(3600)).claim("role", "ADMIN").build();
		return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
	}

	// ------------------------------------------------------------------ authentication

	@Test
	void connectWithoutAnAuthorizationHeaderIsRejected() throws Exception {
		StompTestClient client = connectRaw(null);
		assertRejected(client, "Bearer token is required");
		assertThatThrownBy(client::awaitConnected).isInstanceOf(AssertionError.class);
	}

	@Test
	void connectWithABadOrExpiredTokenIsRejected() throws Exception {
		assertRejected(connectRaw("Bearer not-a-jwt"), "Invalid or expired access token");
		assertRejected(connectRaw("Bearer " + expiredToken()), "Invalid or expired access token");
		assertRejected(connectRaw("Basic dXNlcjpwYXNz"), "Bearer token is required");
		assertRejected(connectRaw("Bearer "), "Bearer token is required");

		// a token signed with another key
		JwtEncoder foreign = new NimbusJwtEncoder(new ImmutableSecret<>(
				new SecretKeySpec("another-secret-another-secret-another-secret".getBytes(UTF_8), "HmacSHA256")));
		Instant now = Instant.now();
		String forged = foreign.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
				JwtClaimsSet.builder().subject("1").issuedAt(now).expiresAt(now.plusSeconds(600)).claim("role", "ADMIN").build()))
				.getTokenValue();
		assertRejected(connectRaw("Bearer " + forged), "Invalid or expired access token");
	}

	@Test
	void aValidTokenConnects() throws Exception {
		StompTestClient client = connect(newActor(Role.REQUESTER));
		assertThat(client.awaitConnected().isConnected()).isTrue();
	}

	@Test
	void handshakeOriginsAreSameOriginPlusTheConfiguredList() throws Exception {
		Actor agent = newActor(Role.AGENT);
		String bearer = "Bearer " + agent.token();

		StompTestClient foreign = StompTestClient.connect(port, bearer, "http://evil.example", json);
		open.add(foreign);
		assertThatThrownBy(foreign::awaitConnected).isInstanceOf(AssertionError.class);

		StompTestClient sameOrigin = StompTestClient.connect(port, bearer, "http://localhost:" + port, json);
		open.add(sameOrigin);
		assertThat(sameOrigin.awaitConnected().isConnected()).isTrue();

		StompTestClient devServer = StompTestClient.connect(port, bearer, "http://localhost:4200", json);
		open.add(devServer);
		assertThat(devServer.awaitConnected().isConnected()).isTrue();
	}

	// ------------------------------------------------------------------ authorization

	@Test
	void requesterCannotSubscribeToTheIncidentFeed() throws Exception {
		StompTestClient requester = connect(newActor(Role.REQUESTER));
		requester.subscribeUnchecked("/topic/incidents");
		assertRejected(requester, "not allowed");
	}

	@Test
	void everyoneMaySubscribeToTheirOwnNotificationQueueButNothingElseIsAllowed() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		notificationFeed(connect(requester), requester); // does not throw: subscription is active

		Actor agent = newActor(Role.AGENT);
		for (String forbidden : List.of("/topic/other", "/queue/notifications", "/user/queue/other", "/topic/incidents/1",
				"/user/someone-else/queue/notifications")) {
			StompTestClient client = connect(agent);
			client.subscribeUnchecked(forbidden);
			assertRejected(client, "not allowed");
		}
	}

	@Test
	void clientsCannotSendMessagesIntoTheBroker() throws Exception {
		Actor agent = newActor(Role.AGENT);
		Feed victim = incidentFeed(connect(newActor(Role.ADMIN)));

		StompTestClient forger = connect(agent);
		forger.send("/topic/incidents", Map.of("type", "CREATED", "incidentId", 1));
		assertRejected(forger, "cannot send");
		forger = connect(agent);
		forger.send("/app/anything", Map.of("x", 1));
		assertRejected(forger, "cannot send");

		assertNothingMore(victim); // the forged event never reached a subscriber
	}

	// ------------------------------------------------------------------ live events

	@Test
	void staffReceiveAnIncidentEventAfterAnAssignIsCommitted() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		Actor assignee = newActor(Role.AGENT);
		Feed feed = incidentFeed(connect(newActor(Role.ADMIN)));
		JsonNode incident = createIncident(requester);
		long id = incident.get("id").asLong();

		JsonNode created = feed.next(forIncident(id));
		assertThat(created.get("type").asString()).isEqualTo("CREATED");
		assertThat(created.get("assigneeId").isNull()).isTrue();
		assertThat(created.get("actorId").asLong()).isEqualTo(requester.id());

		JsonNode assigned = assign(agent, incident, assignee);

		JsonNode event = feed.next(forIncident(id));
		assertThat(event.propertyNames()).containsExactlyInAnyOrder("type", "incidentId", "key", "status", "priority",
				"assigneeId", "version", "actorId", "occurredAt");
		assertThat(event.get("type").asString()).isEqualTo("ASSIGNED");
		assertThat(event.get("key").asString()).isEqualTo(incident.get("key").asString());
		assertThat(event.get("status").asString()).isEqualTo("OPEN");
		assertThat(event.get("priority").asString()).isEqualTo("P3");
		assertThat(event.get("assigneeId").asLong()).isEqualTo(assignee.id());
		assertThat(event.get("version").asLong()).isEqualTo(assigned.get("version").asLong());
		assertThat(event.get("actorId").asLong()).isEqualTo(agent.id());
		assertThat(Instant.parse(event.get("occurredAt").asString())).isBefore(Instant.now().plusSeconds(5));
	}

	@Test
	void theAssigneeReceivesAPersistedNotificationOnTheirQueueAndNobodyElseDoes() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		Actor assignee = newActor(Role.AGENT);
		Feed assigneeFeed = notificationFeed(connect(assignee), assignee);
		Feed actorFeed = notificationFeed(connect(agent), agent);
		Feed requesterFeed = notificationFeed(connect(requester), requester);
		JsonNode incident = createIncident(requester);
		long id = incident.get("id").asLong();

		assign(agent, incident, assignee);

		JsonNode n = assigneeFeed.next(forIncident(id));
		assertThat(n.propertyNames()).containsExactlyInAnyOrder("id", "type", "message", "incidentId", "read", "createdAt");
		assertThat(n.get("type").asString()).isEqualTo("ASSIGNED");
		assertThat(n.get("message").asString()).startsWith(incident.get("key").asString() + " was assigned to you by ");
		assertThat(n.get("read").asBoolean()).isFalse();
		// the pushed DTO is the persisted row
		assertThat(jdbc.queryForObject("select user_id from notifications where id = ?", Long.class, n.get("id").asLong()))
				.isEqualTo(assignee.id());
		assertNothingMore(assigneeFeed);
		assertNothingMore(actorFeed); // the actor is never notified of their own action
		assertNothingMore(requesterFeed);
	}

	@Test
	void theLiveFeedAndTheNotificationCenterAgree() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		Feed requesterFeed = notificationFeed(connect(requester), requester);
		JsonNode incident = assign(agent, createIncident(requester), agent);
		long id = incident.get("id").asLong();

		transition(agent, incident, "IN_PROGRESS", null);

		JsonNode pushed = requesterFeed.next(forIncident(id));
		assertThat(pushed.get("type").asString()).isEqualTo("STATUS_CHANGED");
		JsonNode listed = items(json(get(requester, "/api/notifications")).get("content")).get(0);
		assertThat(listed.get("id").asLong()).isEqualTo(pushed.get("id").asLong());
		assertThat(listed.get("message").asString()).isEqualTo(pushed.get("message").asString());
	}

	@Test
	void nothingIsPublishedWhenARequestFailsWithAStaleVersion() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		Actor assignee = newActor(Role.AGENT);
		Feed incidents = incidentFeed(connect(newActor(Role.ADMIN)));
		Feed notifications = notificationFeed(connect(assignee), assignee);
		JsonNode incident = createIncident(requester);
		long id = incident.get("id").asLong();
		assertThat(incidents.next(forIncident(id)).get("type").asString()).isEqualTo("CREATED");

		post(agent, "/api/incidents/" + id + "/assign", Map.of("version", 99, "assigneeId", assignee.id()))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
		assertThat(incidents.messages.poll(300, TimeUnit.MILLISECONDS)).isNull();
		assertNothingMore(notifications);

		// a correct request afterwards is the first and only thing delivered
		assign(agent, incident, assignee);
		assertThat(incidents.next(forIncident(id)).get("type").asString()).isEqualTo("ASSIGNED");
		assertThat(notifications.next(forIncident(id)).get("type").asString()).isEqualTo("ASSIGNED");
	}

	@Test
	void nothingIsPublishedWhenTheTransactionRollsBackAfterTheEventWasPublished() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		Actor admin = newActor(Role.ADMIN);
		Actor assignee = newActor(Role.AGENT);
		Feed incidents = incidentFeed(connect(agent));
		Feed adminNotifications = notificationFeed(connect(admin), admin);
		JsonNode incident = createIncident(requester);
		long id = incident.get("id").asLong();
		assertThat(incidents.next(forIncident(id)).get("type").asString()).isEqualTo("CREATED");

		// ESCALATED notifies all admins; the surrounding transaction then fails
		assertThatThrownBy(() -> rollbackProbe.publishThenFail(id, IncidentDomainEvent.Type.ESCALATED, agent.id()))
				.isInstanceOf(IllegalStateException.class);

		assertThat(jdbc.queryForObject("select count(*) from notifications where incident_id = ?", Integer.class, id)).isZero();
		assertThat(incidents.messages.poll(300, TimeUnit.MILLISECONDS)).isNull();
		assertNothingMore(adminNotifications);

		// and the pipeline is still alive: the next real change goes through, and it is the first thing delivered
		assign(agent, incident, assignee);
		JsonNode next = incidents.next(forIncident(id));
		assertThat(next.get("type").asString()).isEqualTo("ASSIGNED");
	}

	@Test
	void slaBreachesArePushedToStaffAndToTheAssignee() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		Actor assignee = newActor(Role.AGENT);
		Feed incidents = incidentFeed(connect(agent));
		Feed notifications = notificationFeed(connect(assignee), assignee);
		JsonNode incident = assign(agent, createIncident(requester, "Late " + uid(), Priority.P2, Category.NETWORK), assignee);
		long id = incident.get("id").asLong();
		jdbc.update("update incidents set response_due_at = now() - interval '2 hours', "
				+ "resolution_due_at = now() - interval '1 hour' where id = ?", id);

		scanner.scan();

		JsonNode event = incidents.next(m -> forIncident(id).test(m) && "SLA_BREACHED".equals(m.get("type").asString()));
		assertThat(event.get("actorId").isNull()).isTrue(); // the system, not a person
		assertThat(event.get("assigneeId").asLong()).isEqualTo(assignee.id());
		assertThat(event.get("version").asLong()).isGreaterThan(incident.get("version").asLong());
		JsonNode n = notifications.next(m -> forIncident(id).test(m) && "SLA_BREACHED".equals(m.get("type").asString()));
		assertThat(n.get("message").asString()).isEqualTo(incident.get("key").asString() + " (P2) breached its SLA");
	}

	// ------------------------------------------------------------------ the Redis relay (another instance's events)

	private ObjectNode incidentPayload(long incidentId, String type) {
		ObjectNode p = json.createObjectNode();
		p.put("type", type);
		p.put("incidentId", incidentId);
		p.put("key", "INC-" + incidentId);
		p.put("status", "IN_PROGRESS");
		p.put("priority", "P1");
		p.putNull("assigneeId");
		p.put("version", 7);
		p.put("actorId", 99);
		p.put("occurredAt", "2026-12-05T10:00:00Z");
		return p;
	}

	private void publishFromAnotherInstance(String kind, Long targetUserId, ObjectNode payload) {
		ObjectNode envelope = json.createObjectNode();
		envelope.put("kind", kind);
		if (targetUserId != null) {
			envelope.put("targetUserId", targetUserId);
		}
		envelope.set("payload", payload);
		envelope.put("origin", "instance-b");
		redis.convertAndSend("ims:events", json.writeValueAsString(envelope));
	}

	@Test
	void anIncidentEnvelopeFromAnotherInstanceReachesLocalStaffSessions() throws Exception {
		Feed staff = incidentFeed(connect(newActor(Role.AGENT)));
		long incidentId = 880_000_000L + (System.nanoTime() % 1_000_000);

		publishFromAnotherInstance("INCIDENT", null, incidentPayload(incidentId, "STATUS_CHANGED"));

		JsonNode event = staff.next(forIncident(incidentId));
		assertThat(event.get("type").asString()).isEqualTo("STATUS_CHANGED");
		assertThat(event.get("key").asString()).isEqualTo("INC-" + incidentId);
		assertThat(event.get("status").asString()).isEqualTo("IN_PROGRESS");
		assertThat(event.get("priority").asString()).isEqualTo("P1");
		assertThat(event.get("version").asLong()).isEqualTo(7);
		assertThat(event.get("actorId").asLong()).isEqualTo(99);
		assertThat(event.get("assigneeId").isNull()).isTrue();
		assertThat(event.get("occurredAt").asString()).isEqualTo("2026-12-05T10:00:00Z");
	}

	@Test
	void aNotificationEnvelopeIsDeliveredOnlyToItsTargetUser() throws Exception {
		Actor target = newActor(Role.AGENT);
		Actor bystander = newActor(Role.AGENT);
		Feed targetFeed = notificationFeed(connect(target), target);
		Feed bystanderFeed = notificationFeed(connect(bystander), bystander);
		ObjectNode payload = json.createObjectNode();
		payload.put("id", 424242);
		payload.put("type", "ESCALATED");
		payload.put("message", "INC-1 was escalated to P1 by Someone");
		payload.put("incidentId", 1);
		payload.put("read", false);
		payload.put("createdAt", "2026-12-05T10:00:00Z");

		publishFromAnotherInstance("NOTIFICATION", target.id(), payload);

		JsonNode n = targetFeed.next(m -> m.get("id").asLong() == 424242);
		assertThat(n.get("type").asString()).isEqualTo("ESCALATED");
		assertThat(n.get("message").asString()).isEqualTo("INC-1 was escalated to P1 by Someone");
		assertThat(n.get("read").asBoolean()).isFalse();
		assertNothingMore(bystanderFeed);
	}

	@Test
	void aMalformedMessageOnTheChannelIsDroppedWithoutBreakingTheSubscription() throws Exception {
		Feed staff = incidentFeed(connect(newActor(Role.AGENT)));
		long incidentId = 870_000_000L + (System.nanoTime() % 1_000_000);

		redis.convertAndSend("ims:events", "this is not json");
		redis.convertAndSend("ims:events", "{\"kind\":\"NOTIFICATION\",\"payload\":{}}"); // no target user
		redis.convertAndSend("ims:events", "{\"kind\":\"SOMETHING_NEW\",\"payload\":{}}");
		publishFromAnotherInstance("INCIDENT", null, incidentPayload(incidentId, "UPDATED"));

		assertThat(staff.next(forIncident(incidentId)).get("type").asString()).isEqualTo("UPDATED");
	}

	@Test
	void committedChangesAreRelayedAsEnvelopesWithTheDocumentedShape() throws Exception {
		BlockingQueue<JsonNode> envelopes = new LinkedBlockingQueue<>();
		RedisMessageListenerContainer spy = new RedisMessageListenerContainer();
		spy.setConnectionFactory(redisConnectionFactory);
		spy.addMessageListener((message, pattern) -> envelopes.add(json.readTree(new String(message.getBody(), UTF_8))),
				new ChannelTopic("ims:events"));
		spy.afterPropertiesSet();
		spy.start();
		try {
			Actor requester = newActor(Role.REQUESTER);
			Actor agent = newActor(Role.AGENT);
			Actor assignee = newActor(Role.AGENT);
			JsonNode incident = createIncident(requester);
			long id = incident.get("id").asLong();
			assign(agent, incident, assignee);

			JsonNode created = nextEnvelope(envelopes, e -> e.get("payload").has("incidentId")
					&& e.get("payload").get("incidentId").asLong() == id && "CREATED".equals(e.get("payload").get("type").asString()));
			assertThat(created.get("kind").asString()).isEqualTo("INCIDENT");
			assertThat(created.get("targetUserId") == null || created.get("targetUserId").isNull()).isTrue();
			assertThat(created.get("origin").asString()).isEqualTo("local"); // ims.instance-id default

			JsonNode notification = nextEnvelope(envelopes, e -> "NOTIFICATION".equals(e.get("kind").asString())
					&& e.get("payload").get("incidentId").asLong() == id);
			assertThat(notification.get("targetUserId").asLong()).isEqualTo(assignee.id());
			assertThat(notification.get("payload").get("type").asString()).isEqualTo("ASSIGNED");
			assertThat(notification.get("origin").asString()).isEqualTo("local");
		}
		finally {
			spy.destroy();
		}
	}

	private static JsonNode nextEnvelope(BlockingQueue<JsonNode> queue, Predicate<JsonNode> matching) throws Exception {
		long deadline = System.nanoTime() + StompTestClient.TIMEOUT.toNanos();
		while (true) {
			JsonNode e = queue.poll(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
			if (e == null) {
				throw new AssertionError("no matching envelope on ims:events");
			}
			if (matching.test(e)) {
				return e;
			}
		}
	}

	// ------------------------------------------------------------------ metrics

	@Test
	void theSessionGaugeFollowsConnectionsAndDisconnections() throws Exception {
		double idle = 0;
		Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> sessions() == idle); // earlier tests' sockets closed

		StompTestClient first = connect(newActor(Role.AGENT));
		first.awaitConnected();
		Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> sessions() == idle + 1);
		StompTestClient second = connect(newActor(Role.REQUESTER));
		second.awaitConnected();
		Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> sessions() == idle + 2);

		first.close();
		Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> sessions() == idle + 1);
		second.close();
		Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> sessions() == idle);
	}

	private double sessions() {
		return meters.get("ims.websocket.sessions").gauge().value();
	}
}
