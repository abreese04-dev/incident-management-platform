package com.ims.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import javax.crypto.spec.SecretKeySpec;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import com.ims.support.AbstractIntegrationTest;
import com.ims.user.Role;
import com.nimbusds.jose.jwk.source.ImmutableSecret;

import tools.jackson.databind.JsonNode;

class AuthIT extends AbstractIntegrationTest {

	private static final String REFRESH = "ims_refresh";

	@Autowired
	JwtDecoder jwtDecoder;
	@Autowired
	JwtEncoder jwtEncoder;

	private ResultActions login(String email, String password) throws Exception {
		return postAnon("/api/auth/login", Map.of("email", email, "password", password));
	}

	private ResultActions refreshWith(String cookieValue) throws Exception {
		var req = MockMvcRequestBuilders.post("/api/auth/refresh");
		if (cookieValue != null) {
			req.cookie(new Cookie(REFRESH, cookieValue));
		}
		return mvc.perform(req);
	}

	private static String cookieValue(ResultActions r) {
		Cookie c = r.andReturn().getResponse().getCookie(REFRESH);
		assertThat(c).as("ims_refresh cookie").isNotNull();
		return c.getValue();
	}

	private int unrevokedInFamilyOf(String raw) throws Exception {
		return jdbc.queryForObject("""
				select count(*) from refresh_tokens
				where revoked_at is null and family_id = (select family_id from refresh_tokens where token_hash = ?)""",
				Integer.class, sha256(raw));
	}

	private static String sha256(String raw) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
	}

	// ------------------------------------------------------------------ register

	@Test
	void registerCreatesARequesterWithNormalisedEmailAndNeverLeaksTheHash() throws Exception {
		String local = "New.User-" + uid();
		ResultActions r = postAnon("/api/auth/register", Map.of("email", "  " + local + "@Example.COM ",
				"password", PASSWORD, "fullName", "  New User  "));

		r.andExpect(status().isCreated())
				.andExpect(jsonPath("$.email").value(local.toLowerCase() + "@example.com"))
				.andExpect(jsonPath("$.fullName").value("New User"))
				.andExpect(jsonPath("$.role").value("REQUESTER"))
				.andExpect(jsonPath("$.active").value(true))
				.andExpect(jsonPath("$.passwordHash").doesNotExist())
				.andExpect(jsonPath("$.password").doesNotExist());
		long id = json(r).get("id").asLong();

		assertThat(jdbc.queryForObject("select password_hash from users where id = ?", String.class, id)).startsWith("$2");
		assertThat(jdbc.queryForObject("select count(*) from audit_events where action = 'USER_REGISTERED' and entity_id = ? and actor_id = ?",
				Integer.class, id, id)).isEqualTo(1);
	}

	@Test
	void registerIgnoresAnAttemptToChooseTheRole() throws Exception {
		postAnon("/api/auth/register", "{\"email\":\"sneaky-" + uid() + "@test.dev\",\"password\":\"" + PASSWORD
				+ "\",\"fullName\":\"Sneaky\",\"role\":\"ADMIN\"}")
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.role").value("REQUESTER"));
	}

	@Test
	void registeringAnExistingEmailInAnyCaseIsAConflict() throws Exception {
		String email = "dupe-" + uid() + "@test.dev";
		postAnon("/api/auth/register", Map.of("email", email, "password", PASSWORD, "fullName", "One")).andExpect(status().isCreated());

		postAnon("/api/auth/register", Map.of("email", email.toUpperCase(), "password", PASSWORD, "fullName", "Two"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("EMAIL_TAKEN"))
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
	}

	@Test
	void registerValidatesEveryField() throws Exception {
		ResultActions r = postAnon("/api/auth/register", Map.of("email", "not-an-email", "password", "short", "fullName", " "));
		r.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.status").value(400));
		List<String> fields = json(r).get("errors").valueStream().map(e -> e.get("field").asString()).toList();
		assertThat(fields).containsExactlyInAnyOrder("email", "password", "fullName");
	}

	@Test
	void passwordLongerThanBcryptsLimitIsRejected() throws Exception {
		postAnon("/api/auth/register", Map.of("email", "long-" + uid() + "@test.dev", "password", "x".repeat(73), "fullName", "L"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors[0].field").value("password"));
	}

	@Test
	void passwordsAreLimitedInUtf8BytesNotCharacters() throws Exception {
		// 40 two-byte characters = 80 bytes: far fewer than 72 characters, but more than BCrypt would read
		String tooLong = "é".repeat(40);
		postAnon("/api/auth/register", Map.of("email", "bytes-" + uid() + "@test.dev", "password", tooLong, "fullName", "B"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.errors[0].field").value("password"));
		postAnon("/api/auth/login", Map.of("email", "someone@test.dev", "password", tooLong))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
				.andExpect(jsonPath("$.errors[0].field").value("password"));

		// exactly 72 bytes (36 x 2) is fine, and the full password is what gets hashed
		String atLimit = "é".repeat(36);
		postAnon("/api/auth/register", Map.of("email", "bytes-ok-" + uid() + "@test.dev", "password", atLimit, "fullName", "B"))
				.andExpect(status().isCreated());
	}

	// ------------------------------------------------------------------ login

	@Test
	void loginReturnsAJwtAndSetsAHardenedRefreshCookie() throws Exception {
		Actor u = newActor(Role.AGENT);
		ResultActions r = login("  " + u.email().toUpperCase() + " ", PASSWORD);

		r.andExpect(status().isOk())
				.andExpect(jsonPath("$.tokenType").value("Bearer"))
				.andExpect(jsonPath("$.expiresIn").value(900))
				.andExpect(jsonPath("$.user.email").value(u.email()))
				.andExpect(jsonPath("$.user.role").value("AGENT"))
				.andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.allOf(
						org.hamcrest.Matchers.startsWith(REFRESH + "="),
						org.hamcrest.Matchers.containsString("HttpOnly"),
						org.hamcrest.Matchers.containsString("SameSite=Strict"),
						org.hamcrest.Matchers.containsString("Path=/api/auth"),
						org.hamcrest.Matchers.containsString("Max-Age=604800"))));

		Jwt jwt = jwtDecoder.decode(json(r).get("accessToken").asString());
		assertThat(jwt.getSubject()).isEqualTo(String.valueOf(u.id()));
		assertThat(jwt.<String>getClaim("role")).isEqualTo("AGENT");
		assertThat(jwt.<String>getClaim("email")).isEqualTo(u.email());
		assertThat(jwt.<String>getClaim("name")).startsWith("Test AGENT");
		assertThat(jwt.getExpiresAt()).isEqualTo(jwt.getIssuedAt().plusSeconds(900));
		assertThat(jwt.getHeaders()).containsEntry("alg", "HS256");
	}

	@Test
	void theRefreshTokenIsNeverInTheBodyAndOnlyItsHashIsStored() throws Exception {
		Actor u = newActor(Role.REQUESTER);
		ResultActions r = login(u.email(), PASSWORD);
		String raw = cookieValue(r);

		assertThat(r.andReturn().getResponse().getContentAsString()).doesNotContain(raw);
		assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where token_hash = ?", Integer.class, raw)).isZero();
		assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where token_hash = ? and user_id = ?", Integer.class,
				sha256(raw), u.id())).isEqualTo(1);
		assertThat(raw).matches("[A-Za-z0-9_-]{43}");
	}

	@Test
	void wrongPasswordAndUnknownEmailLookTheSame() throws Exception {
		Actor u = newActor(Role.REQUESTER);
		String bad = json(login(u.email(), "wrong-password")).get("detail").asString();
		login(u.email(), "wrong-password").andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
		login("nobody-" + uid() + "@test.dev", "whatever1")
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
				.andExpect(jsonPath("$.detail").value(bad));
	}

	@Test
	void inactiveUserCannotLogInEvenWithTheRightPassword() throws Exception {
		String email = "inactive-" + uid() + "@test.dev";
		insertUser(email, Role.REQUESTER, false);
		login(email, PASSWORD).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
	}

	@Test
	void loginRequiresBothFields() throws Exception {
		postAnon("/api/auth/login", Map.of("email", "", "password", ""))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
	}

	// ------------------------------------------------------------------ refresh rotation

	@Test
	void refreshRotatesTheTokenAndIssuesAWorkingAccessToken() throws Exception {
		Actor u = newActor(Role.AGENT);
		String first = cookieValue(login(u.email(), PASSWORD));

		ResultActions r = refreshWith(first);
		r.andExpect(status().isOk()).andExpect(jsonPath("$.user.id").value(u.id()));
		String second = cookieValue(r);
		assertThat(second).isNotEqualTo(first);
		assertThat(r.andReturn().getResponse().getHeader("Set-Cookie")).contains("HttpOnly", "SameSite=Strict", "Path=/api/auth");

		String access = json(r).get("accessToken").asString();
		mvc.perform(auth(MockMvcRequestBuilders.get("/api/auth/me"), access))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.email").value(u.email()));

		// the new token rotates again, and both generations share one family
		String third = cookieValue(refreshWith(second).andExpect(status().isOk()));
		assertThat(third).isNotIn(first, second);
		assertThat(jdbc.queryForObject("select count(distinct family_id) from refresh_tokens where token_hash in (?, ?, ?)",
				Integer.class, sha256(first), sha256(second), sha256(third))).isEqualTo(1);
	}

	@Test
	void reusingARotatedTokenRevokesTheWholeFamily() throws Exception {
		Actor u = newActor(Role.REQUESTER);
		String first = cookieValue(login(u.email(), PASSWORD));
		String second = cookieValue(refreshWith(first).andExpect(status().isOk()));

		// an attacker replays the already used token well after the grace period
		expireRotationGrace(first);
		refreshWith(first).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

		// the legitimate successor is dead too: the user must log in again
		refreshWith(second).andExpect(status().isUnauthorized());
		assertThat(unrevokedInFamilyOf(first)).isZero();
	}

	/** Moves the rotation of a token far into the past, as if the reuse happened long after the refresh (the clock is real). */
	private void expireRotationGrace(String raw) throws Exception {
		jdbc.update("update refresh_tokens set revoked_at = now() - interval '1 minute' where token_hash = ?", sha256(raw));
	}

	private String revokedReason(String raw) throws Exception {
		return jdbc.queryForObject("select revoked_reason from refresh_tokens where token_hash = ?", String.class, sha256(raw));
	}

	@Test
	void aConcurrentRefreshWithTheJustRotatedTokenIs401ButDoesNotLogTheUserOut() throws Exception {
		Actor u = newActor(Role.REQUESTER);
		String first = cookieValue(login(u.email(), PASSWORD));
		String second = cookieValue(refreshWith(first).andExpect(status().isOk()));
		assertThat(revokedReason(first)).isEqualTo("ROTATED");

		// the losing tab of the same refresh race (or a reload before the first response was stored)
		refreshWith(first).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

		// the family is untouched: the winner's new token still works and rotates on
		assertThat(unrevokedInFamilyOf(first)).isEqualTo(1);
		String third = cookieValue(refreshWith(second).andExpect(status().isOk()));
		assertThat(third).isNotIn(first, second);
		// repeated losing attempts inside the grace period are all harmless
		refreshWith(first).andExpect(status().isUnauthorized());
		refreshWith(third).andExpect(status().isOk());
	}

	@Test
	void reuseAfterTheGracePeriodRevokesTheFamilyAndRecordsWhy() throws Exception {
		Actor u = newActor(Role.REQUESTER);
		String first = cookieValue(login(u.email(), PASSWORD));
		String second = cookieValue(refreshWith(first).andExpect(status().isOk()));
		expireRotationGrace(first);

		refreshWith(first).andExpect(status().isUnauthorized());

		assertThat(revokedReason(first)).isEqualTo("ROTATED");
		assertThat(revokedReason(second)).isEqualTo("REUSE");
		refreshWith(second).andExpect(status().isUnauthorized());
	}

	@Test
	void aLoggedOutTokenGetsNoGraceAndLogoutIsRecorded() throws Exception {
		Actor u = newActor(Role.REQUESTER);
		String raw = cookieValue(login(u.email(), PASSWORD));
		mvc.perform(MockMvcRequestBuilders.post("/api/auth/logout").cookie(new Cookie(REFRESH, raw))).andExpect(status().isNoContent());
		assertThat(revokedReason(raw)).isEqualTo("LOGOUT");

		// presented again right away: still rejected, and it is handled as reuse (no grace for a logout)
		refreshWith(raw).andExpect(status().isUnauthorized());
		assertThat(revokedReason(raw)).isEqualTo("LOGOUT");
		assertThat(unrevokedInFamilyOf(raw)).isZero();
	}

	@Test
	void aLogoutRightAfterARotationKillsTheFamilyEvenInsideTheGracePeriod() throws Exception {
		Actor u = newActor(Role.REQUESTER);
		String first = cookieValue(login(u.email(), PASSWORD));
		String second = cookieValue(refreshWith(first).andExpect(status().isOk()));

		mvc.perform(MockMvcRequestBuilders.post("/api/auth/logout").cookie(new Cookie(REFRESH, second))).andExpect(status().isNoContent());

		refreshWith(second).andExpect(status().isUnauthorized());
		assertThat(unrevokedInFamilyOf(first)).isZero();
	}

	@Test
	void reuseDetectionOnlyAffectsTheCompromisedFamily() throws Exception {
		Actor u = newActor(Role.REQUESTER);
		String laptop = cookieValue(login(u.email(), PASSWORD));
		String phone = cookieValue(login(u.email(), PASSWORD));
		String laptop2 = cookieValue(refreshWith(laptop).andExpect(status().isOk()));
		expireRotationGrace(laptop);
		refreshWith(laptop).andExpect(status().isUnauthorized()); // replay on the laptop family

		refreshWith(laptop2).andExpect(status().isUnauthorized());
		refreshWith(phone).andExpect(status().isOk()); // other device untouched
	}

	@Test
	void refreshWithoutOrWithGarbageCookieIsUnauthorized() throws Exception {
		refreshWith(null).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
		refreshWith("not-a-real-token").andExpect(status().isUnauthorized());
	}

	@Test
	void expiredRefreshTokenIsRejected() throws Exception {
		Actor u = newActor(Role.REQUESTER);
		String raw = cookieValue(login(u.email(), PASSWORD));
		jdbc.update("update refresh_tokens set expires_at = now() - interval '1 minute' where token_hash = ?", sha256(raw));
		refreshWith(raw).andExpect(status().isUnauthorized());
	}

	@Test
	void deactivatedUserCannotRefresh() throws Exception {
		Actor u = newActor(Role.REQUESTER);
		String raw = cookieValue(login(u.email(), PASSWORD));
		jdbc.update("update users set active = false where id = ?", u.id());
		refreshWith(raw).andExpect(status().isUnauthorized());
		assertThat(unrevokedInFamilyOf(raw)).isZero();
	}

	// ------------------------------------------------------------------ logout

	@Test
	void logoutRevokesTheFamilyAndClearsTheCookie() throws Exception {
		Actor u = newActor(Role.REQUESTER);
		String raw = cookieValue(login(u.email(), PASSWORD));

		MvcResult out = mvc.perform(MockMvcRequestBuilders.post("/api/auth/logout").cookie(new Cookie(REFRESH, raw)))
				.andExpect(status().isNoContent())
				.andReturn();
		String cleared = out.getResponse().getHeader("Set-Cookie");
		assertThat(cleared).startsWith(REFRESH + "=;").contains("Max-Age=0", "Path=/api/auth", "HttpOnly", "SameSite=Strict");

		refreshWith(raw).andExpect(status().isUnauthorized());
	}

	@Test
	void logoutIsIdempotentAndWorksWithoutACookie() throws Exception {
		mvc.perform(MockMvcRequestBuilders.post("/api/auth/logout")).andExpect(status().isNoContent());
		mvc.perform(MockMvcRequestBuilders.post("/api/auth/logout").cookie(new Cookie(REFRESH, "unknown"))).andExpect(status().isNoContent());
	}

	@Test
	void logoutOnlyEndsTheSessionItBelongsTo() throws Exception {
		Actor u = newActor(Role.REQUESTER);
		String laptop = cookieValue(login(u.email(), PASSWORD));
		String phone = cookieValue(login(u.email(), PASSWORD));
		mvc.perform(MockMvcRequestBuilders.post("/api/auth/logout").cookie(new Cookie(REFRESH, laptop))).andExpect(status().isNoContent());
		refreshWith(phone).andExpect(status().isOk());
	}

	// ------------------------------------------------------------------ access tokens and the 401 body

	@Test
	void missingTokenReturnsTheContractProblemBodyWithARequestId() throws Exception {
		MvcResult r = mvc.perform(MockMvcRequestBuilders.get("/api/incidents"))
				.andExpect(status().isUnauthorized())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(header().exists("X-Request-Id"))
				.andExpect(header().string("WWW-Authenticate", "Bearer"))
				.andExpect(jsonPath("$.status").value(401))
				.andExpect(jsonPath("$.title").value("Unauthorized"))
				.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
				.andExpect(jsonPath("$.instance").value("/api/incidents"))
				.andReturn();
		JsonNode body = json.readTree(r.getResponse().getContentAsString());
		assertThat(body.get("requestId").asString()).isEqualTo(r.getResponse().getHeader("X-Request-Id"));
	}

	@Test
	void malformedExpiredAndForeignSignedTokensAreAllUnauthorized() throws Exception {
		Actor u = newActor(Role.ADMIN);
		Instant now = Instant.now();

		String expired = jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
				JwtClaimsSet.builder().subject(String.valueOf(u.id())).claim("role", "ADMIN")
						.issuedAt(now.minusSeconds(7200)).expiresAt(now.minusSeconds(3600)).build())).getTokenValue();

		JwtEncoder foreign = new NimbusJwtEncoder(new ImmutableSecret<>(new SecretKeySpec(
				"another-secret-key-of-at-least-32-bytes!".getBytes(StandardCharsets.UTF_8), "HmacSHA256")));
		String forged = foreign.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
				JwtClaimsSet.builder().subject(String.valueOf(u.id())).claim("role", "ADMIN")
						.issuedAt(now).expiresAt(now.plusSeconds(600)).build())).getTokenValue();

		for (String token : List.of("garbage", expired, forged)) {
			mvc.perform(auth(MockMvcRequestBuilders.get("/api/users"), token))
					.andExpect(status().isUnauthorized())
					.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
		}
	}

	@Test
	void meReturnsTheCurrentUser() throws Exception {
		Actor u = newActor(Role.AGENT);
		get(u, "/api/auth/me").andExpect(status().isOk()).andExpect(jsonPath("$.id").value(u.id()))
				.andExpect(jsonPath("$.role").value("AGENT"));
	}

	@Test
	void publicEndpointsDoNotNeedAToken() throws Exception {
		getAnon("/v3/api-docs").andExpect(status().isOk()).andExpect(jsonPath("$.info.title").exists())
				.andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"));
	}
}
