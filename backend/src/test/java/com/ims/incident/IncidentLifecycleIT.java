package com.ims.incident;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.ims.incident.event.IncidentDomainEvent;
import com.ims.support.AbstractIntegrationTest;
import com.ims.user.Role;

import tools.jackson.databind.JsonNode;

class IncidentLifecycleIT extends AbstractIntegrationTest {

	private Duration policyResolution(Actor staff, String priority) throws Exception {
		for (JsonNode p : items(json(get(staff, "/api/sla-policies")))) {
			if (p.get("priority").asString().equals(priority)) {
				return Duration.ofMinutes(p.get("resolutionMinutes").asLong());
			}
		}
		throw new AssertionError("no policy for " + priority);
	}

	private Duration policyResponse(Actor staff, String priority) throws Exception {
		for (JsonNode p : items(json(get(staff, "/api/sla-policies")))) {
			if (p.get("priority").asString().equals(priority)) {
				return Duration.ofMinutes(p.get("responseMinutes").asLong());
			}
		}
		throw new AssertionError("no policy for " + priority);
	}

	private static Instant instant(JsonNode n) {
		return Instant.parse(n.asString());
	}

	private static String base(JsonNode incident) {
		return "/api/incidents/" + incident.get("id").asLong();
	}

	@Test
	void fullLifecycleWritesAuditRowsAndPublishesDomainEventsInOrder() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);

		// create
		JsonNode created = createIncident(requester, "Lifecycle " + uid(), Priority.P2, Category.NETWORK);
		long id = created.get("id").asLong();
		assertThat(created.get("key").asString()).isEqualTo("INC-" + id);
		assertThat(created.get("status").asString()).isEqualTo("OPEN");
		assertThat(created.get("reporter").get("id").asLong()).isEqualTo(requester.id());
		assertThat(created.get("assignee").isNull()).isTrue();
		assertThat(created.get("version").asLong()).isZero();
		assertThat(created.get("escalationLevel").asInt()).isZero();
		assertThat(created.get("slaState").asString()).isEqualTo("ON_TRACK");
		assertThat(created.get("slaBreached").asBoolean()).isFalse();
		assertThat(created.get("firstResponseAt").isNull()).isTrue();
		Instant createdAt = instant(created.get("createdAt"));
		assertThat(Duration.between(createdAt, instant(created.get("resolutionDueAt")))).isEqualTo(policyResolution(agent, "P2"));
		assertThat(Duration.between(createdAt, instant(created.get("responseDueAt")))).isEqualTo(policyResponse(agent, "P2"));

		// assign
		JsonNode assigned = assign(agent, created, agent);
		assertThat(assigned.get("assignee").get("id").asLong()).isEqualTo(agent.id());
		assertThat(assigned.get("version").asLong()).isEqualTo(1);

		// first public staff comment = first response; it does NOT bump the version (conditional bulk update)
		post(agent, base(created) + "/comments", Map.of("body", "Looking into it", "internal", false)).andExpect(status().isCreated());
		JsonNode afterComment = getIncident(agent, id);
		assertThat(afterComment.get("firstResponseAt").isNull()).isFalse();
		assertThat(afterComment.get("version").asLong()).isEqualTo(1);

		// work it
		JsonNode inProgress = transition(agent, afterComment, "IN_PROGRESS", null);
		assertThat(inProgress.get("firstResponseAt")).isEqualTo(afterComment.get("firstResponseAt"));
		JsonNode onHold = transition(agent, inProgress, "ON_HOLD", null);
		JsonNode resumed = transition(agent, onHold, "IN_PROGRESS", null);

		// resolving needs a note
		post(agent, base(created) + "/transition",
				Map.of("version", resumed.get("version").asLong(), "targetStatus", "RESOLVED"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.errors[0].field").value("resolutionNote"));
		post(agent, base(created) + "/transition",
				Map.of("version", resumed.get("version").asLong(), "targetStatus", "RESOLVED", "resolutionNote", "  "))
				.andExpect(status().isBadRequest());

		JsonNode resolved = transition(agent, resumed, "RESOLVED", "Replaced the faulty switch");
		assertThat(resolved.get("status").asString()).isEqualTo("RESOLVED");
		assertThat(resolved.get("resolvedAt").isNull()).isFalse();
		assertThat(resolved.get("resolutionNote").asString()).isEqualTo("Replaced the faulty switch");
		assertThat(resolved.get("slaState").asString()).isEqualTo("MET");

		// the reporter confirms
		JsonNode closed = transition(requester, resolved, "CLOSED", null);
		assertThat(closed.get("status").asString()).isEqualTo("CLOSED");
		assertThat(closed.get("closedAt").isNull()).isFalse();
		assertThat(instant(closed.get("closedAt"))).isAfterOrEqualTo(instant(closed.get("resolvedAt")));

		// CLOSED is terminal
		post(agent, base(created) + "/transition", Map.of("version", closed.get("version").asLong(), "targetStatus", "IN_PROGRESS"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVALID_TRANSITION"));

		// audit rows, one per mutation, all in the same transaction as the change
		assertThat(auditCount("INCIDENT_CREATED", id)).isEqualTo(1);
		assertThat(auditCount("INCIDENT_ASSIGNED", id)).isEqualTo(1);
		assertThat(auditCount("COMMENT_ADDED", id)).isEqualTo(1);
		assertThat(auditCount("INCIDENT_STATUS_CHANGED", id)).isEqualTo(5); // IP, hold, IP, resolved, closed

		JsonNode history = json(get(agent, base(created) + "/history"));
		List<JsonNode> entries = items(history);
		assertThat(entries).hasSize(8);
		assertThat(entries.get(0).get("action").asString()).isEqualTo("INCIDENT_STATUS_CHANGED");
		assertThat(entries.get(0).get("details").get("to").asString()).isEqualTo("CLOSED");
		assertThat(entries.get(0).get("actor").get("id").asLong()).isEqualTo(requester.id());
		assertThat(entries.get(0).get("entityType").asString()).isEqualTo("INCIDENT");
		JsonNode oldest = entries.get(entries.size() - 1);
		assertThat(oldest.get("action").asString()).isEqualTo("INCIDENT_CREATED");
		assertThat(oldest.get("actor").get("id").asLong()).isEqualTo(requester.id());
		assertThat(oldest.get("actor").get("email").asString()).isEqualTo(requester.email());
		for (int i = 1; i < entries.size(); i++) {
			assertThat(instant(entries.get(i - 1).get("createdAt"))).isAfterOrEqualTo(instant(entries.get(i).get("createdAt")));
		}

		// domain events, published inside the transaction, in causal order
		List<IncidentDomainEvent> events = applicationEvents.stream(IncidentDomainEvent.class)
				.filter(e -> e.incidentId() == id).toList();
		assertThat(events).extracting(IncidentDomainEvent::type).containsExactly(
				IncidentDomainEvent.Type.CREATED, IncidentDomainEvent.Type.ASSIGNED, IncidentDomainEvent.Type.COMMENTED,
				IncidentDomainEvent.Type.STATUS_CHANGED, IncidentDomainEvent.Type.STATUS_CHANGED,
				IncidentDomainEvent.Type.STATUS_CHANGED, IncidentDomainEvent.Type.STATUS_CHANGED,
				IncidentDomainEvent.Type.STATUS_CHANGED);
		IncidentDomainEvent assignedEvent = events.get(1);
		assertThat(assignedEvent.assigneeId()).isEqualTo(agent.id());
		assertThat(assignedEvent.previousAssigneeId()).isNull();
		assertThat(assignedEvent.reporterId()).isEqualTo(requester.id());
		assertThat(assignedEvent.actorId()).isEqualTo(agent.id());
		IncidentDomainEvent commented = events.get(2);
		assertThat(commented.commentPublic()).isTrue();
		assertThat(commented.commentAuthorId()).isEqualTo(agent.id());
		IncidentDomainEvent last = events.get(7);
		assertThat(last.previousStatus()).isEqualTo(Status.RESOLVED);
		assertThat(last.status()).isEqualTo(Status.CLOSED);
		assertThat(last.version()).isEqualTo(closed.get("version").asLong());
	}

	@Test
	void reporterCanReopenAResolvedIncidentWhichClearsTheResolution() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		JsonNode incident = createIncident(requester);
		incident = transition(agent, incident, "IN_PROGRESS", null);
		incident = transition(agent, incident, "RESOLVED", "Rebooted it");
		assertThat(incident.get("resolvedAt").isNull()).isFalse();

		JsonNode reopened = transition(requester, incident, "IN_PROGRESS", null);

		assertThat(reopened.get("status").asString()).isEqualTo("IN_PROGRESS");
		assertThat(reopened.get("resolvedAt").isNull()).isTrue();
		assertThat(reopened.get("resolutionNote").isNull()).isTrue();
		assertThat(reopened.get("closedAt").isNull()).isTrue();
	}

	@Test
	void requesterIsLimitedToConfirmOrReopenOnTheirOwnIncident() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		JsonNode incident = createIncident(requester);
		long version = incident.get("version").asLong();

		// cancelling (OPEN -> CLOSED) and picking it up are staff-only
		post(requester, base(incident) + "/transition", Map.of("version", version, "targetStatus", "CLOSED"))
				.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
		post(requester, base(incident) + "/transition", Map.of("version", version, "targetStatus", "IN_PROGRESS"))
				.andExpect(status().isForbidden());
		assertThat(getIncident(requester, incident.get("id").asLong()).get("status").asString()).isEqualTo("OPEN");
	}

	@Test
	void staffCanCancelAnOpenIncident() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		JsonNode cancelled = transition(agent, createIncident(requester), "CLOSED", null);

		assertThat(cancelled.get("status").asString()).isEqualTo("CLOSED");
		assertThat(cancelled.get("closedAt").isNull()).isFalse();
		assertThat(cancelled.get("resolvedAt").isNull()).isTrue();
		assertThat(cancelled.get("slaState").asString()).isEqualTo("MET");
	}

	@Test
	void invalidTransitionsAreConflicts() throws Exception {
		Actor agent = newActor(Role.AGENT);
		JsonNode incident = createIncident(newActor(Role.REQUESTER));
		for (String target : List.of("OPEN", "ON_HOLD", "RESOLVED")) {
			post(agent, base(incident) + "/transition",
					Map.of("version", incident.get("version").asLong(), "targetStatus", target, "resolutionNote", "n"))
					.andExpect(status().isConflict())
					.andExpect(jsonPath("$.code").value("INVALID_TRANSITION"));
		}
		assertThat(auditCount("INCIDENT_STATUS_CHANGED", incident.get("id").asLong())).isZero();
	}

	@Test
	void staleVersionIsA409OnEveryMutationAndChangesNothing() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		Actor otherAgent = newActor(Role.AGENT);
		JsonNode seen = createIncident(requester); // version 0, which both agents saw
		long id = seen.get("id").asLong();

		assign(agent, seen, agent); // wins: version becomes 1

		post(otherAgent, base(seen) + "/assign", Map.of("version", 0, "assigneeId", otherAgent.id()))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
		patch(otherAgent, base(seen), Map.of("version", 0, "title", "Lost update")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("STALE_VERSION"));
		post(otherAgent, base(seen) + "/transition", Map.of("version", 0, "targetStatus", "IN_PROGRESS"))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
		post(otherAgent, base(seen) + "/escalate", Map.of("version", 0, "reason", "late"))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));

		JsonNode now = getIncident(agent, id);
		assertThat(now.get("assignee").get("id").asLong()).isEqualTo(agent.id());
		assertThat(now.get("title")).isEqualTo(seen.get("title"));
		assertThat(now.get("status").asString()).isEqualTo("OPEN");
		assertThat(now.get("escalationLevel").asInt()).isZero();
		assertThat(now.get("version").asLong()).isEqualTo(1);
		// rejected calls leave no audit trace
		assertThat(auditCount("INCIDENT_ASSIGNED", id)).isEqualTo(1);
		assertThat(auditCount("INCIDENT_UPDATED", id)).isZero();
		assertThat(auditCount("INCIDENT_ESCALATED", id)).isZero();
	}

	@Test
	void assignRulesAreEnforced() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		JsonNode incident = createIncident(requester);
		long version = incident.get("version").asLong();
		long inactiveAgent = insertUser("inactive-agent-" + uid() + "@test.dev", Role.AGENT, false);

		for (Object assigneeId : List.of(requester.id(), inactiveAgent, 999_999_999L)) {
			post(agent, base(incident) + "/assign", Map.of("version", version, "assigneeId", assigneeId))
					.andExpect(status().isUnprocessableContent())
					.andExpect(jsonPath("$.code").value("BUSINESS_RULE"));
		}
		Actor admin = newActor(Role.ADMIN);
		JsonNode toAdmin = assign(agent, incident, admin); // admins are valid assignees
		assertThat(toAdmin.get("assignee").get("id").asLong()).isEqualTo(admin.id());

		// null unassigns
		post(agent, base(incident) + "/assign", "{\"version\":" + toAdmin.get("version").asLong() + ",\"assigneeId\":null}")
				.andExpect(status().isOk()).andExpect(jsonPath("$.assignee").value(org.hamcrest.Matchers.nullValue()));
		assertThat(auditCount("INCIDENT_ASSIGNED", incident.get("id").asLong())).isEqualTo(2);
	}

	@Test
	void escalatingRaisesPriorityUntilP1RecalculatesDueDatesAndKeepsCountingLevels() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		JsonNode incident = createIncident(requester, "Escalate " + uid(), Priority.P3, Category.SECURITY);
		Instant createdAt = instant(incident.get("createdAt"));

		List<String> expectedPriorities = List.of("P2", "P1", "P1");
		for (int level = 1; level <= 3; level++) {
			ResultActionsHolder r = new ResultActionsHolder(post(agent, base(incident) + "/escalate",
					Map.of("version", incident.get("version").asLong(), "reason", "Escalation " + level)));
			incident = r.body();
			assertThat(incident.get("escalationLevel").asInt()).isEqualTo(level);
			assertThat(incident.get("priority").asString()).isEqualTo(expectedPriorities.get(level - 1));
			assertThat(Duration.between(createdAt, instant(incident.get("resolutionDueAt"))))
					.isEqualTo(policyResolution(agent, expectedPriorities.get(level - 1)));
			assertThat(Duration.between(createdAt, instant(incident.get("responseDueAt"))))
					.isEqualTo(policyResponse(agent, expectedPriorities.get(level - 1)));
		}
		long id = incident.get("id").asLong();
		assertThat(auditCount("INCIDENT_ESCALATED", id)).isEqualTo(3);
		JsonNode firstEscalation = items(json(get(agent, base(incident) + "/history"))).stream()
				.filter(e -> e.get("action").asString().equals("INCIDENT_ESCALATED")).reduce((a, b) -> b).orElseThrow();
		assertThat(firstEscalation.get("details").get("reason").asString()).isEqualTo("Escalation 1");
		assertThat(firstEscalation.get("details").get("priority").get(0).asString()).isEqualTo("P3");
		assertThat(applicationEvents.stream(IncidentDomainEvent.class)
				.filter(e -> e.incidentId() == id && e.type() == IncidentDomainEvent.Type.ESCALATED).count()).isEqualTo(3);

		post(agent, base(incident) + "/escalate", Map.of("version", incident.get("version").asLong(), "reason", ""))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("reason"));
	}

	@Test
	void patchingPriorityRecalculatesDueDatesFromCreatedAtAndAuditsTheChanges() throws Exception {
		Actor agent = newActor(Role.AGENT);
		JsonNode incident = createIncident(newActor(Role.REQUESTER), "Patch " + uid(), Priority.P4, Category.OTHER);
		Instant createdAt = instant(incident.get("createdAt"));

		ResultActionsHolder r = new ResultActionsHolder(patch(agent, base(incident), Map.of(
				"version", incident.get("version").asLong(), "priority", "P1", "title", "Renamed incident",
				"category", "SECURITY")));
		JsonNode patched = r.body();

		assertThat(patched.get("priority").asString()).isEqualTo("P1");
		assertThat(patched.get("title").asString()).isEqualTo("Renamed incident");
		assertThat(patched.get("category").asString()).isEqualTo("SECURITY");
		assertThat(Duration.between(createdAt, instant(patched.get("resolutionDueAt")))).isEqualTo(policyResolution(agent, "P1"));
		assertThat(patched.get("version").asLong()).isEqualTo(1);

		JsonNode audit = items(json(get(agent, base(incident) + "/history"))).get(0);
		assertThat(audit.get("action").asString()).isEqualTo("INCIDENT_UPDATED");
		assertThat(audit.get("details").get("changes").get("priority").get(0).asString()).isEqualTo("P4");
		assertThat(audit.get("details").get("changes").get("priority").get(1).asString()).isEqualTo("P1");
		assertThat(audit.get("details").get("changes").has("title")).isTrue();
	}

	@Test
	void theSlaOutcomeOfAResolvedOrClosedIncidentCannotBeRewrittenByPriorityOrEscalation() throws Exception {
		Actor agent = newActor(Role.AGENT);
		Actor requester = newActor(Role.REQUESTER);
		JsonNode incident = createIncident(requester, "Late " + uid(), Priority.P3, Category.OTHER);
		JsonNode assigned = assign(agent, incident, agent);
		JsonNode resolved = transition(agent, transition(agent, assigned, "IN_PROGRESS", null), "RESOLVED", "Fixed");
		Instant due = instant(resolved.get("resolutionDueAt"));
		assertPriorityAndEscalationAreLocked(agent, resolved);

		// a resolved incident can be reopened, and then both operations are legal again (separate incident)
		JsonNode other = transition(agent, transition(agent, assign(agent, createIncident(requester), agent), "IN_PROGRESS", null),
				"RESOLVED", "Fixed");
		assertPriorityAndEscalationAreLocked(agent, other);
		JsonNode reopened = transition(agent, other, "IN_PROGRESS", null);
		post(agent, base(reopened) + "/escalate", Map.of("version", reopened.get("version").asLong(), "reason", "again"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.priority").value("P2"));

		JsonNode closed = transition(requester, resolved, "CLOSED", null);
		assertPriorityAndEscalationAreLocked(agent, closed);
		JsonNode unchanged = getIncident(agent, closed.get("id").asLong());
		assertThat(unchanged.get("priority").asString()).isEqualTo("P3");
		assertThat(unchanged.get("escalationLevel").asInt()).isZero();
		assertThat(instant(unchanged.get("resolutionDueAt"))).isEqualTo(due);
		assertThat(auditCount("INCIDENT_ESCALATED", closed.get("id").asLong())).isZero();

		// title, description and category stay editable (and echoing the current priority is not a change)
		patch(agent, base(unchanged), Map.of("version", unchanged.get("version").asLong(), "title", "Renamed after close",
				"category", "NETWORK", "priority", "P3"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.title").value("Renamed after close"))
				.andExpect(jsonPath("$.priority").value("P3"));
	}

	private void assertPriorityAndEscalationAreLocked(Actor agent, JsonNode incident) throws Exception {
		long version = incident.get("version").asLong();
		patch(agent, base(incident), Map.of("version", version, "priority", "P4"))
				.andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("BUSINESS_RULE"));
		post(agent, base(incident) + "/escalate", Map.of("version", version, "reason", "rewrite history"))
				.andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("BUSINESS_RULE"));
	}

	@Test
	void postingTheFirstResponseNeverBumpsTheVersionSoAConcurrentEditorIsNotLockedOut() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		Actor otherAgent = newActor(Role.AGENT);
		JsonNode incident = createIncident(requester); // version 0, which both agents have on screen
		long id = incident.get("id").asLong();

		post(agent, base(incident) + "/comments", Map.of("body", "We are on it", "internal", false)).andExpect(status().isCreated());

		JsonNode after = getIncident(agent, id);
		assertThat(after.get("firstResponseAt").isNull()).isFalse();
		assertThat(after.get("version").asLong()).isZero();
		assertThat(jdbc.queryForObject("select version from incidents where id = ?", Long.class, id)).isZero();
		// the other agent still holds version 0: before this change the comment had bumped it, so this was a 409
		patch(otherAgent, base(incident), Map.of("version", 0, "title", "Edited by the other agent"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
		// and the first response survived that later write (the entity write must not overwrite it with null)
		assertThat(getIncident(agent, id).get("firstResponseAt")).isEqualTo(after.get("firstResponseAt"));
	}

	@Test
	void aCommentNeverFailsWithStaleVersionWhenTheIncidentWasEditedMeanwhile() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		JsonNode incident = createIncident(requester);
		long id = incident.get("id").asLong();
		// someone else edits the incident between the agent's page load and the comment
		patch(agent, base(incident), Map.of("version", 0, "title", "Edited first")).andExpect(status().isOk());

		post(agent, base(incident) + "/comments", Map.of("body", "Replying", "internal", false)).andExpect(status().isCreated());

		JsonNode after = getIncident(agent, id);
		assertThat(after.get("firstResponseAt").isNull()).isFalse();
		assertThat(after.get("title").asString()).isEqualTo("Edited first");
		assertThat(after.get("version").asLong()).isEqualTo(1);
	}

	@Test
	void aPatchThatChangesNothingDoesNotBumpTheVersionOrWriteAudit() throws Exception {
		Actor agent = newActor(Role.AGENT);
		JsonNode incident = createIncident(newActor(Role.REQUESTER));
		patch(agent, base(incident), Map.of("version", 0, "title", incident.get("title").asString()))
				.andExpect(status().isOk()).andExpect(jsonPath("$.version").value(0));
		assertThat(auditCount("INCIDENT_UPDATED", incident.get("id").asLong())).isZero();
	}

	@Test
	void creationIsValidated() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		post(requester, "/api/incidents", Map.of("title", "ab", "description", "", "priority", "P3", "category", "OTHER"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.errors.length()").value(2));
		post(requester, "/api/incidents", "{\"title\":\"Valid title\",\"description\":\"d\"}")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		post(requester, "/api/incidents", "{\"title\":\"Valid title\",\"description\":\"d\",\"priority\":\"P9\",\"category\":\"OTHER\"}")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("BAD_REQUEST"));
		post(requester, "/api/incidents", Map.of("title", "t".repeat(201), "description", "d", "priority", "P3", "category", "OTHER"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors[0].field").value("title"));
	}

	@Test
	void onlyAPublicReplyByStaffOtherThanTheReporterCountsAsFirstResponse() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		Actor agent = newActor(Role.AGENT);
		JsonNode incident = createIncident(requester);
		long id = incident.get("id").asLong();
		String comments = base(incident) + "/comments";

		post(requester, comments, Map.of("body", "Any news?", "internal", false)).andExpect(status().isCreated());
		post(agent, comments, Map.of("body", "internal only", "internal", true)).andExpect(status().isCreated());
		assertThat(getIncident(agent, id).get("firstResponseAt").isNull()).isTrue();
		assertThat(getIncident(agent, id).get("version").asLong()).isZero();

		post(agent, comments, Map.of("body", "We are on it", "internal", false)).andExpect(status().isCreated());
		JsonNode responded = getIncident(agent, id);
		assertThat(responded.get("firstResponseAt").isNull()).isFalse();

		post(agent, comments, Map.of("body", "Update", "internal", false)).andExpect(status().isCreated());
		assertThat(getIncident(agent, id).get("firstResponseAt")).isEqualTo(responded.get("firstResponseAt"));
		assertThat(auditCount("COMMENT_ADDED", id)).isEqualTo(4);
	}

	@Test
	void aStaffMemberCommentingOnTheirOwnIncidentIsNotAFirstResponse() throws Exception {
		Actor agent = newActor(Role.AGENT);
		JsonNode incident = createIncident(agent);
		post(agent, base(incident) + "/comments", Map.of("body", "note to self", "internal", false)).andExpect(status().isCreated());
		assertThat(getIncident(agent, incident.get("id").asLong()).get("firstResponseAt").isNull()).isTrue();
	}

	@Test
	void commentValidationRejectsBlankAndOversizedBodies() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		String comments = base(createIncident(requester)) + "/comments";
		post(requester, comments, Map.of("body", "  ", "internal", false)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors[0].field").value("body"));
		post(requester, comments, Map.of("body", "x".repeat(5001), "internal", false)).andExpect(status().isBadRequest());
	}

	@Test
	void slaStateMovesFromOnTrackToAtRiskToBreachedAsTheDueDateApproaches() throws Exception {
		Actor agent = newActor(Role.AGENT);
		JsonNode incident = createIncident(newActor(Role.REQUESTER));
		long id = incident.get("id").asLong();

		// 100 minute window, 10 minutes left: below the 25% threshold
		jdbc.update("update incidents set created_at = now() - interval '90 minutes', resolution_due_at = now() + interval '10 minutes' where id = ?", id);
		assertThat(getIncident(agent, id).get("slaState").asString()).isEqualTo("AT_RISK");

		jdbc.update("update incidents set resolution_due_at = now() - interval '1 minute' where id = ?", id);
		JsonNode breached = getIncident(agent, id);
		assertThat(breached.get("slaState").asString()).isEqualTo("BREACHED");

		// flagged by the scanner (later milestone) even though the date is in the future
		jdbc.update("update incidents set resolution_due_at = now() + interval '1 day', sla_breached = true where id = ?", id);
		JsonNode flagged = getIncident(agent, id);
		assertThat(flagged.get("slaState").asString()).isEqualTo("BREACHED");
		assertThat(flagged.get("slaBreached").asBoolean()).isTrue();
	}

	/** Small adapter so the parsed body can be read right after the status was asserted. */
	private final class ResultActionsHolder {
		private final org.springframework.test.web.servlet.ResultActions actions;

		ResultActionsHolder(org.springframework.test.web.servlet.ResultActions actions) throws Exception {
			actions.andExpect(status().isOk());
			this.actions = actions;
		}

		JsonNode body() throws Exception {
			return json(actions);
		}
	}
}
