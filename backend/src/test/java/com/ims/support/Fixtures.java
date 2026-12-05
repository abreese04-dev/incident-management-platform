package com.ims.support;

import java.time.Clock;
import java.time.Instant;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import com.ims.common.config.ImsProperties;

import org.springframework.test.util.ReflectionTestUtils;

import com.ims.incident.Category;
import com.ims.incident.Incident;
import com.ims.incident.Priority;
import com.ims.user.Role;
import com.ims.user.User;

/** Builders for entities in plain unit tests (ids and versions are normally assigned by the database/JPA). */
public final class Fixtures {

	public static final Instant NOW = Instant.parse("2026-12-05T12:00:00Z");

	private Fixtures() {
	}

	/** Properties for unit tests: 7d refresh TTL, 10s reuse grace, no cached TTL overrides, no protected demo accounts. */
	public static ImsProperties props() {
		return props(Duration.ofSeconds(10), List.of());
	}

	public static ImsProperties props(Duration refreshReuseGrace, List<String> protectedEmails) {
		return new ImsProperties(new ImsProperties.Jwt("x".repeat(32), Duration.ofMinutes(15), false),
				new ImsProperties.Auth(Duration.ofDays(7), false, refreshReuseGrace),
				new ImsProperties.Cache(Duration.ofMinutes(10), Map.of()),
				new ImsProperties.Sla(false, Duration.ofSeconds(60)), new ImsProperties.Websocket(List.of()),
				new ImsProperties.Demo(protectedEmails), "test");
	}

	public static Clock clockAt(Instant instant) {
		return Clock.fixed(instant, ZoneOffset.UTC);
	}

	public static User user(long id, Role role) {
		return user(id, role, true);
	}

	public static User user(long id, Role role, boolean active) {
		User u = new User("user" + id + "@test.dev", "hash", "User " + id, role, NOW.minusSeconds(86_400));
		ReflectionTestUtils.setField(u, "id", id);
		u.setActive(active);
		return u;
	}

	/** An OPEN P3 incident created at {@link #NOW} minus one hour, with a 4h response and 24h resolution window. */
	public static Incident incident(long id, User reporter, long version) {
		Instant created = NOW.minusSeconds(3600);
		Incident i = new Incident("Printer on fire", "It is smoking", Priority.P3, Category.HARDWARE, reporter, created,
				created.plusSeconds(4 * 3600), created.plusSeconds(24 * 3600));
		ReflectionTestUtils.setField(i, "id", id);
		ReflectionTestUtils.setField(i, "version", version);
		return i;
	}
}
