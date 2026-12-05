package com.ims.demo;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ims.incident.Category;
import com.ims.incident.Priority;
import com.ims.incident.Status;
import com.ims.user.Role;

import tools.jackson.databind.json.JsonMapper;

/**
 * Seeds a reproducible demo data set (fixed random seed, timestamps relative to "now") when the {@code demo}
 * profile is active and the database has no users yet. It writes with JDBC batches and explicit timestamps because
 * the service layer would stamp everything with the current time.
 */
@Component
@Profile("demo")
public class DemoDataSeeder implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

	static final String PASSWORD = "Demo123!";
	static final int INCIDENT_COUNT = 250;
	static final long SEED = 20260101L;
	private static final int HISTORY_DAYS = 30;

	private record Person(long id, String email, String name, Role role) {
	}

	private record Seed(String email, String name, Role role) {
	}

	private static final List<Seed> USERS = List.of(
			new Seed("admin@ims.dev", "Ada Admin", Role.ADMIN),
			new Seed("alex.agent@ims.dev", "Alex Rivera", Role.AGENT),
			new Seed("sam.agent@ims.dev", "Sam Chen", Role.AGENT),
			new Seed("jordan.agent@ims.dev", "Jordan Patel", Role.AGENT),
			new Seed("riley@ims.dev", "Riley Brooks", Role.REQUESTER),
			new Seed("morgan@ims.dev", "Morgan Lee", Role.REQUESTER));

	private final JdbcTemplate jdbc;
	private final PasswordEncoder encoder;
	private final Clock clock;
	private final JsonMapper json;
	private final TransactionTemplate tx;

	public DemoDataSeeder(JdbcTemplate jdbc, PasswordEncoder encoder, Clock clock, JsonMapper json,
			PlatformTransactionManager txManager) {
		this.jdbc = jdbc;
		this.encoder = encoder;
		this.clock = clock;
		this.json = json;
		this.tx = new TransactionTemplate(txManager);
	}

	@Override
	public void run(ApplicationArguments args) {
		Integer existing = jdbc.queryForObject("select count(*) from users", Integer.class);
		if (existing != null && existing > 0) {
			log.info("Demo data seeding skipped: database already has users.");
			return;
		}
		long started = System.currentTimeMillis();
		tx.executeWithoutResult(status -> seed());
		log.info("Demo data seeded in {} ms ({} incidents, password '{}').", System.currentTimeMillis() - started,
				INCIDENT_COUNT, PASSWORD);
	}

	private void seed() {
		Instant now = Instant.now(clock);
		Random rnd = new Random(SEED);

		List<Person> people = insertUsers(now);
		List<Person> admins = people.stream().filter(p -> p.role() == Role.ADMIN).toList();
		List<Person> agents = people.stream().filter(p -> p.role() == Role.AGENT).toList();
		List<Person> staff = people.stream().filter(p -> p.role().isStaff()).toList();
		List<Person> requesters = people.stream().filter(p -> p.role() == Role.REQUESTER).toList();

		Map<Priority, int[]> sla = new EnumMap<>(Priority.class);
		jdbc.query("select priority, response_minutes, resolution_minutes from sla_policies", rs -> {
			sla.put(Priority.valueOf(rs.getString(1)), new int[] { rs.getInt(2), rs.getInt(3) });
		});

		List<Object[]> incidentRows = new ArrayList<>();
		List<Object[]> commentRows = new ArrayList<>();
		List<Object[]> auditRows = new ArrayList<>();
		long commentId = 0;

		for (Person u : people) {
			auditRows.add(audit(admins.get(0).id(), "USER_CREATED", "USER", u.id(),
					Map.of("email", u.email(), "role", u.role().name()), now.minus(Duration.ofDays(HISTORY_DAYS + 5))));
		}

		for (int id = 1; id <= INCIDENT_COUNT; id++) {
			Category category = pickWeighted(rnd, Category.class, new double[] { .18, .17, .30, .20, .08, .07 });
			List<String[]> templates = DemoContent.TEMPLATES.get(category);
			String[] template = templates.get(rnd.nextInt(templates.size()));
			String title = fill(template[0], rnd);
			String description = fill(template[1], rnd);

			long ageMin = 20 + (long) (rnd.nextDouble() * (HISTORY_DAYS * 24 * 60 - 20));
			Instant createdAt = now.minus(Duration.ofMinutes(ageMin)).minusSeconds(rnd.nextInt(60));
			long ageSec = Duration.between(createdAt, now).toSeconds();

			Priority initial = pickWeighted(rnd, Priority.class, new double[] { .05, .20, .50, .25 });
			int level = rnd.nextDouble() < 0.08 ? (rnd.nextDouble() < 0.2 ? 2 : 1) : 0;
			Priority priority = initial;
			for (int l = 0; l < level; l++) {
				priority = priority.escalated();
			}
			int[] policy = sla.get(priority);
			Instant responseDue = createdAt.plus(Duration.ofMinutes(policy[0]));
			Instant resolutionDue = createdAt.plus(Duration.ofMinutes(policy[1]));

			Person reporter = rnd.nextDouble() < 0.88 ? requesters.get(rnd.nextInt(requesters.size()))
					: agents.get(rnd.nextInt(agents.size()));

			Status status = pickStatus(rnd, ageSec, policy[1] * 60L);
			boolean cancelled = status == Status.CLOSED && level == 0 && rnd.nextDouble() < 0.05;

			Instant firstResponseAt = null;
			Instant resolvedAt = null;
			Instant closedAt = null;
			String resolutionNote = null;
			Person assignee = null;
			Instant assignedAt = null;

			if (cancelled) {
				closedAt = createdAt.plusSeconds(Math.max(120, (long) (ageSec * (0.05 + rnd.nextDouble() * 0.6))));
			}
			else {
				boolean responded = status != Status.OPEN || (ageSec > 900 && rnd.nextDouble() < 0.25);
				if (responded) {
					double factor = rnd.nextDouble() < 0.8 ? 0.1 + rnd.nextDouble() * 0.85 : 1.05 + rnd.nextDouble() * 1.9;
					long frSec = Math.max(60, (long) (policy[0] * 60 * factor));
					frSec = Math.min(frSec, (long) (ageSec * 0.6));
					firstResponseAt = createdAt.plusSeconds(frSec);
				}
				if (status == Status.RESOLVED || status == Status.CLOSED) {
					double factor = rnd.nextDouble() < 0.75 ? 0.15 + rnd.nextDouble() * 0.8 : 1.05 + rnd.nextDouble() * 1.45;
					long resSec = (long) (policy[1] * 60 * factor);
					resSec = Math.min(resSec, (long) (ageSec * 0.8));
					long frSec = Duration.between(createdAt, firstResponseAt).toSeconds();
					if (resSec <= frSec + 120) {
						frSec = Math.max(60, resSec / 2);
						firstResponseAt = createdAt.plusSeconds(frSec);
						resSec = Math.max(resSec, frSec + 120);
					}
					resolvedAt = createdAt.plusSeconds(resSec);
					resolutionNote = fill(template[2], rnd);
					if (status == Status.CLOSED) {
						long room = Duration.between(resolvedAt, now).toSeconds();
						long delay = 300 + (long) (rnd.nextDouble() * 72 * 3600);
						delay = Math.max(60, Math.min(delay, (long) (room * 0.9)));
						closedAt = resolvedAt.plusSeconds(delay);
					}
				}
				boolean needsAssignee = status != Status.OPEN || firstResponseAt != null || rnd.nextDouble() < 0.6;
				if (needsAssignee) {
					assignee = rnd.nextDouble() < 0.05 ? staff.get(0) : agents.get(rnd.nextInt(agents.size()));
					Instant bound = firstResponseAt != null ? firstResponseAt : now;
					long window = Math.max(60, Duration.between(createdAt, bound).toSeconds());
					assignedAt = createdAt.plusSeconds(30 + (long) (rnd.nextDouble() * (window * 0.8)));
					if (!assignedAt.isBefore(now)) {
						assignedAt = createdAt.plusSeconds(30);
					}
				}
			}

			Instant completedAt = closedAt != null && resolvedAt == null ? closedAt : resolvedAt;
			boolean breached = status.isDone() ? completedAt.isAfter(resolutionDue) : now.isAfter(resolutionDue);

			// ---- audit trail and comments for this incident
			long incidentId = id;
			int version = 0;
			Instant lastTouch = createdAt;
			auditRows.add(audit(reporter.id(), "INCIDENT_CREATED", "INCIDENT", incidentId,
					Map.of("title", title, "priority", initial.name(), "category", category.name()), createdAt));

			if (assignee != null) {
				Person assigner = rnd.nextDouble() < 0.6 ? assignee : admins.get(0);
				Map<String, Object> d = new LinkedHashMap<>();
				d.put("from", null);
				d.put("to", assignee.id());
				auditRows.add(audit(assigner.id(), "INCIDENT_ASSIGNED", "INCIDENT", incidentId, d, assignedAt));
				version++;
				lastTouch = later(lastTouch, assignedAt);
			}
			if (level > 0) {
				long window = Math.max(120, Duration.between(createdAt, resolvedAt != null ? resolvedAt : now).toSeconds());
				Priority p = initial;
				for (int l = 1; l <= level; l++) {
					Priority next = p.escalated();
					Instant at = createdAt.plusSeconds((long) (window * (0.2 + 0.6 * l / (level + 1.0))));
					Map<String, Object> d = new LinkedHashMap<>();
					d.put("reason", rnd.nextBoolean() ? "Business impact is higher than first reported."
							: "SLA at risk, escalating for faster handling.");
					d.put("level", l);
					d.put("priority", List.of(p.name(), next.name()));
					Person by = assignee != null ? assignee : admins.get(0);
					auditRows.add(audit(by.id(), "INCIDENT_ESCALATED", "INCIDENT", incidentId, d, at));
					version++;
					lastTouch = later(lastTouch, at);
					p = next;
				}
			}
			Person actor = assignee != null ? assignee : admins.get(0);
			if (cancelled) {
				auditRows.add(audit(actor.id(), "INCIDENT_STATUS_CHANGED", "INCIDENT", incidentId,
						Map.of("from", "OPEN", "to", "CLOSED"), closedAt));
				version++;
				lastTouch = later(lastTouch, closedAt);
			}
			else {
				if (status != Status.OPEN) {
					auditRows.add(audit(actor.id(), "INCIDENT_STATUS_CHANGED", "INCIDENT", incidentId,
							Map.of("from", "OPEN", "to", "IN_PROGRESS"), firstResponseAt));
					version++;
					lastTouch = later(lastTouch, firstResponseAt);
				}
				if (status == Status.ON_HOLD) {
					Instant at = firstResponseAt.plusSeconds((long) (Duration.between(firstResponseAt, now).toSeconds()
							* (0.2 + rnd.nextDouble() * 0.6)));
					auditRows.add(audit(actor.id(), "INCIDENT_STATUS_CHANGED", "INCIDENT", incidentId,
							Map.of("from", "IN_PROGRESS", "to", "ON_HOLD"), at));
					version++;
					lastTouch = later(lastTouch, at);
				}
				if (resolvedAt != null) {
					Map<String, Object> d = new LinkedHashMap<>();
					d.put("from", "IN_PROGRESS");
					d.put("to", "RESOLVED");
					d.put("resolutionNote", resolutionNote);
					auditRows.add(audit(actor.id(), "INCIDENT_STATUS_CHANGED", "INCIDENT", incidentId, d, resolvedAt));
					version++;
					lastTouch = later(lastTouch, resolvedAt);
				}
				if (status == Status.CLOSED) {
					Person closer = rnd.nextDouble() < 0.3 ? reporter : actor;
					auditRows.add(audit(closer.id(), "INCIDENT_STATUS_CHANGED", "INCIDENT", incidentId,
							Map.of("from", "RESOLVED", "to", "CLOSED"), closedAt));
					version++;
					lastTouch = later(lastTouch, closedAt);
				}
			}

			// comments: the first public staff comment doubles as the first response
			Instant endBound = closedAt != null ? closedAt : resolvedAt != null ? resolvedAt : now;
			List<Object[]> mine = new ArrayList<>();
			if (firstResponseAt != null && assignee != null && !assignee.equals(reporter) && rnd.nextDouble() < 0.7) {
				mine.add(new Object[] { incidentId, assignee.id(), pick(rnd, DemoContent.COMMENTS_PUBLIC_STAFF), false,
						ts(firstResponseAt) });
			}
			int extra = ageSec < 1800 ? 0 : rnd.nextInt(4);
			for (int c = 0; c < extra; c++) {
				double kind = rnd.nextDouble();
				Instant lo = createdAt.plusSeconds(30);
				if (kind < 0.35) { // requester reply
					Instant at = between(rnd, lo, endBound);
					mine.add(new Object[] { incidentId, reporter.id(), pick(rnd, DemoContent.COMMENTS_PUBLIC_REQUESTER),
							false, ts(at) });
				}
				else if (assignee != null) {
					Instant staffLo = firstResponseAt != null ? firstResponseAt.plusSeconds(30) : lo;
					if (!staffLo.isBefore(endBound)) {
						continue;
					}
					boolean internal = kind < 0.7 || firstResponseAt == null;
					String body = internal ? pick(rnd, DemoContent.COMMENTS_INTERNAL)
							: pick(rnd, DemoContent.COMMENTS_PUBLIC_STAFF);
					mine.add(new Object[] { incidentId, assignee.id(), body, internal, ts(between(rnd, staffLo, endBound)) });
				}
			}
			mine.sort(Comparator.comparing((Object[] o) -> (Timestamp) o[4]));
			for (Object[] c : mine) {
				commentId++;
				commentRows.add(new Object[] { commentId, c[0], c[1], c[2], c[3], c[4] });
				Map<String, Object> d = new LinkedHashMap<>();
				d.put("commentId", commentId);
				d.put("internal", c[3]);
				d.put("firstResponse", firstResponseAt != null && ((Timestamp) c[4]).toInstant().equals(firstResponseAt));
				auditRows.add(audit((Long) c[1], "COMMENT_ADDED", "INCIDENT", incidentId, d, ((Timestamp) c[4]).toInstant()));
				lastTouch = later(lastTouch, ((Timestamp) c[4]).toInstant());
			}

			incidentRows.add(new Object[] { incidentId, title, description, status.name(), priority.name(), category.name(),
					reporter.id(), assignee == null ? null : assignee.id(), level, ts(responseDue), ts(resolutionDue),
					ts(firstResponseAt), ts(resolvedAt), ts(closedAt), resolutionNote, breached, version, ts(createdAt),
					ts(lastTouch) });
		}

		jdbc.batchUpdate("""
				insert into incidents (id, title, description, status, priority, category, reporter_id, assignee_id,
				  escalation_level, response_due_at, resolution_due_at, first_response_at, resolved_at, closed_at,
				  resolution_note, sla_breached, version, created_at, updated_at)
				overriding system value
				values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""", incidentRows);
		jdbc.batchUpdate("""
				insert into incident_comments (id, incident_id, author_id, body, internal, created_at)
				overriding system value values (?,?,?,?,?,?)""", commentRows);
		jdbc.batchUpdate("""
				insert into audit_events (actor_id, action, entity_type, entity_id, details, created_at)
				values (?,?,?,?,?::jsonb,?)""", auditRows);
		jdbc.queryForObject("select setval(pg_get_serial_sequence('incidents','id'), (select max(id) from incidents))",
				Long.class);
		if (commentId > 0) {
			jdbc.queryForObject(
					"select setval(pg_get_serial_sequence('incident_comments','id'), (select max(id) from incident_comments))",
					Long.class);
		}
	}

	private List<Person> insertUsers(Instant now) {
		String hash = encoder.encode(PASSWORD); // BCrypt is slow by design: hash once, reuse for all demo users
		Timestamp created = ts(now.minus(Duration.ofDays(HISTORY_DAYS + 5)));
		List<Object[]> rows = new ArrayList<>();
		for (Seed s : USERS) {
			rows.add(new Object[] { s.email(), hash, s.name(), s.role().name(), created, created });
		}
		jdbc.batchUpdate("insert into users (email, password_hash, full_name, role, created_at, updated_at) values (?,?,?,?,?,?)",
				rows);
		List<Person> people = new ArrayList<>();
		for (Seed s : USERS) {
			Long id = jdbc.queryForObject("select id from users where email = ?", Long.class, s.email());
			people.add(new Person(id, s.email(), s.name(), s.role()));
		}
		return people;
	}

	private Object[] audit(long actorId, String action, String entityType, long entityId, Map<String, Object> details,
			Instant at) {
		return new Object[] { actorId, action, entityType, entityId, json.writeValueAsString(details), ts(at) };
	}

	/**
	 * Completion likelihood depends on age relative to the incident's own resolution window, like a healthy
	 * service desk: most tickets past their window are done, leaving a small, realistic breached backlog.
	 * Brand-new ones cannot have been resolved yet.
	 */
	private static Status pickStatus(Random rnd, long ageSec, long resolutionWindowSec) {
		double ratio = (double) ageSec / resolutionWindowSec;
		double doneP = ratio < 0.25 ? 0.05 : ratio < 1.0 ? 0.45 : ratio < 3.0 ? 0.9 : 0.97;
		double closedP = doneP * 0.85;
		double r = rnd.nextDouble();
		Status s;
		if (r < closedP) {
			s = Status.CLOSED;
		}
		else if (r < doneP) {
			s = Status.RESOLVED;
		}
		else {
			double a = rnd.nextDouble();
			s = a < 0.25 ? Status.OPEN : a < 0.80 ? Status.IN_PROGRESS : Status.ON_HOLD;
		}
		if (ageSec < 15 * 60 && s != Status.OPEN) {
			return Status.OPEN;
		}
		if (ageSec < 60 * 60 && (s == Status.RESOLVED || s == Status.CLOSED)) {
			return Status.IN_PROGRESS;
		}
		return s;
	}

	private static <E extends Enum<E>> E pickWeighted(Random rnd, Class<E> type, double[] weights) {
		E[] values = type.getEnumConstants();
		double r = rnd.nextDouble();
		double acc = 0;
		for (int i = 0; i < values.length; i++) {
			acc += weights[i];
			if (r < acc) {
				return values[i];
			}
		}
		return values[values.length - 1];
	}

	private static String fill(String text, Random rnd) {
		return text
				.replace("{site}", pick(rnd, DemoContent.SITES))
				.replace("{app}", pick(rnd, DemoContent.APPS))
				.replace("{device}", pick(rnd, DemoContent.DEVICES));
	}

	private static <T> T pick(Random rnd, List<T> list) {
		return list.get(rnd.nextInt(list.size()));
	}

	private static Instant between(Random rnd, Instant lo, Instant hi) {
		long span = Math.max(1, Duration.between(lo, hi).toSeconds());
		return lo.plusSeconds((long) (rnd.nextDouble() * span));
	}

	private static Instant later(Instant a, Instant b) {
		return b.isAfter(a) ? b : a;
	}

	private static Timestamp ts(Instant i) {
		return i == null ? null : Timestamp.from(i);
	}
}
