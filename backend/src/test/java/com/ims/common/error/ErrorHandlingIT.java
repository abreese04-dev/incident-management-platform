package com.ims.common.error;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import com.ims.support.AbstractIntegrationTest;
import com.ims.user.Role;

import tools.jackson.databind.JsonNode;

class ErrorHandlingIT extends AbstractIntegrationTest {

	@Test
	void unexpectedErrorsReturnAGenericProblemAndNeverLeakDetails() throws Exception {
		Actor agent = newActor(Role.AGENT);
		MvcResult r = get(agent, "/api/test/probe/boom")
				.andExpect(status().isInternalServerError())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.status").value(500))
				.andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
				.andExpect(jsonPath("$.requestId").exists())
				.andExpect(jsonPath("$.trace").doesNotExist())
				.andReturn();
		String body = r.getResponse().getContentAsString();
		assertThat(body).doesNotContain("secret", "hunter2", "jdbc:", "IllegalStateException", "at com.ims");
		assertThat(json.readTree(body).get("requestId").asString()).isEqualTo(r.getResponse().getHeader("X-Request-Id"));
	}

	@Test
	void malformedJsonIsABadRequest() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		post(requester, "/api/incidents", "{\"title\": \"unterminated")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("BAD_REQUEST"))
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.instance").value("/api/incidents"));
		post(requester, "/api/incidents", "").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"));
	}

	@Test
	void badEnumsAndMistypedParametersAreBadRequests() throws Exception {
		Actor agent = newActor(Role.AGENT);
		get(agent, "/api/incidents?status=NOPE").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"));
		get(agent, "/api/incidents/not-a-number").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"));
		get(agent, "/api/incidents?assigneeId=abc").andExpect(status().isBadRequest());
	}

	@Test
	void missingRequiredParametersNameTheParameter() throws Exception {
		get(newActor(Role.AGENT), "/api/test/probe/required").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("BAD_REQUEST"))
				.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("must")));
	}

	@Test
	void methodParameterConstraintViolationsListTheOffendingField() throws Exception {
		Actor agent = newActor(Role.AGENT);
		get(agent, "/api/test/probe/min?n=0").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.errors[0].field").value("n"))
				.andExpect(jsonPath("$.errors[0].message").exists());
		get(agent, "/api/test/probe/min?n=1").andExpect(status().isOk());
	}

	@Test
	void constraintViolationExceptionsMapToValidationFailed() throws Exception {
		get(newActor(Role.AGENT), "/api/test/validated/min?n=0").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.errors[0].field").value("n"));
	}

	@Test
	void bodyValidationReturnsOneEntryPerBrokenFieldWithTheContractShape() throws Exception {
		Actor requester = newActor(Role.REQUESTER);
		JsonNode body = json(post(requester, "/api/incidents", Map.of("title", " ", "description", " ", "priority", "P3", "category", "OTHER"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.type").value("about:blank"))
				.andExpect(jsonPath("$.title").value("Bad Request"))
				.andExpect(jsonPath("$.status").value(400))
				.andExpect(jsonPath("$.detail").exists())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED")));
		assertThat(items(body.get("errors")).stream().map(e -> e.get("field").asString()).toList())
				.contains("title", "description");
		items(body.get("errors")).forEach(e -> assertThat(e.get("message").asString()).isNotBlank());
	}

	@Test
	void unknownPathsAndWrongMethodsUseTheSameProblemShape() throws Exception {
		Actor agent = newActor(Role.AGENT);
		get(agent, "/api/does-not-exist").andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("NOT_FOUND"))
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
		mvc.perform(auth(MockMvcRequestBuilders.delete("/api/incidents"), agent.token()))
				.andExpect(status().isMethodNotAllowed())
				.andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"))
				.andExpect(header().exists("Allow"));
		mvc.perform(auth(MockMvcRequestBuilders.post("/api/incidents"), agent.token()).contentType(MediaType.TEXT_PLAIN).content("x"))
				.andExpect(status().isUnsupportedMediaType())
				.andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
	}

	@Test
	void forbiddenResponsesUseTheProblemShape() throws Exception {
		get(newActor(Role.REQUESTER), "/api/users").andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"))
				.andExpect(jsonPath("$.title").value("Forbidden"))
				.andExpect(jsonPath("$.instance").value("/api/users"));
	}

	// ------------------------------------------------------------------ request ids

	@Test
	void aSuppliedRequestIdIsEchoedInTheHeaderAndTheErrorBody() throws Exception {
		Actor agent = newActor(Role.AGENT);
		mvc.perform(auth(MockMvcRequestBuilders.get("/api/incidents/999999999"), agent.token()).header("X-Request-Id", "trace-abc.123_X"))
				.andExpect(status().isNotFound())
				.andExpect(header().string("X-Request-Id", "trace-abc.123_X"))
				.andExpect(jsonPath("$.requestId").value("trace-abc.123_X"));
	}

	@Test
	void aMissingRequestIdIsGenerated() throws Exception {
		MvcResult r = mvc.perform(MockMvcRequestBuilders.get("/api/incidents")).andExpect(status().isUnauthorized())
				.andReturn();
		String id = r.getResponse().getHeader("X-Request-Id");
		assertThat(id).isNotBlank();
		assertThat(UUID.fromString(id)).isNotNull();
		assertThat(json.readTree(r.getResponse().getContentAsString()).get("requestId").asString()).isEqualTo(id);
	}

	@Test
	void unsafeOrOversizedRequestIdsAreReplaced() throws Exception {
		for (String bad : new String[] { "has spaces and <script>", "x".repeat(65), "semi;colon" }) {
			String echoed = mvc.perform(MockMvcRequestBuilders.get("/api/incidents").header("X-Request-Id", bad))
					.andReturn().getResponse().getHeader("X-Request-Id");
			assertThat(echoed).isNotEqualTo(bad);
			assertThat(UUID.fromString(echoed)).isNotNull();
		}
	}

	@Test
	void successfulResponsesCarryARequestIdToo() throws Exception {
		get(newActor(Role.AGENT), "/api/incidents").andExpect(status().isOk()).andExpect(header().exists("X-Request-Id"));
	}
}
