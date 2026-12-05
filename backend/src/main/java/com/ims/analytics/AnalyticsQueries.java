package com.ims.analytics;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.ims.analytics.AnalyticsSummary.AgentWorkload;
import com.ims.analytics.AnalyticsSummary.DailyVolume;
import com.ims.user.UserRef;

/**
 * The four native queries behind the dashboard. Everything is aggregated in Postgres (FILTER clauses, a
 * generate_series calendar, a left join over staff), so a request costs four round trips regardless of data size.
 * Day boundaries are UTC calendar days, independent of the session time zone.
 */
@Repository
class AnalyticsQueries {

	/** Same set as {@code Status.ACTIVE}; spelled out because this is SQL. */
	private static final String OPEN = "status in ('OPEN', 'IN_PROGRESS', 'ON_HOLD')";

	/** The scalar numbers; the *Seconds averages are null when no row qualifies. */
	record Totals(long open, long unassigned, long breachedOpen, long createdInWindow, long resolvedInWindow,
			long resolvedWithinSla, Double resolveSeconds, Double respondSeconds) {
	}

	/** Counts per enum name for each breakdown; a missing name means zero. */
	record Breakdowns(Map<String, Long> status, Map<String, Long> priority, Map<String, Long> category) {
	}

	private final NamedParameterJdbcTemplate jdbc;

	AnalyticsQueries(NamedParameterJdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	Totals totals(Instant now, Instant windowStart) {
		String sql = """
				select
				  count(*) filter (where %1$s) as open_count,
				  count(*) filter (where %1$s and assignee_id is null) as unassigned_count,
				  count(*) filter (where %1$s and (sla_breached or resolution_due_at < :now)) as breached_open_count,
				  count(*) filter (where created_at >= :from) as created_count,
				  count(*) filter (where resolved_at >= :from) as resolved_count,
				  count(*) filter (where resolved_at >= :from and resolved_at <= resolution_due_at and not sla_breached) as resolved_in_sla_count,
				  avg(extract(epoch from (resolved_at - created_at))) filter (where resolved_at >= :from) as resolve_seconds,
				  avg(extract(epoch from (first_response_at - created_at)))
				      filter (where created_at >= :from and first_response_at is not null) as respond_seconds
				from incidents""".formatted(OPEN);
		return jdbc.queryForObject(sql, params(now, windowStart), (rs, i) -> new Totals(rs.getLong("open_count"),
				rs.getLong("unassigned_count"), rs.getLong("breached_open_count"), rs.getLong("created_count"),
				rs.getLong("resolved_count"), rs.getLong("resolved_in_sla_count"), nullableDouble(rs, "resolve_seconds"),
				nullableDouble(rs, "respond_seconds")));
	}

	Breakdowns breakdowns(Instant windowStart) {
		String sql = """
				select 'status' as dim, status as k, count(*) as n from incidents group by status
				union all
				select 'priority', priority, count(*) from incidents where %s group by priority
				union all
				select 'category', category, count(*) from incidents where created_at >= :from group by category"""
				.formatted(OPEN);
		Map<String, Map<String, Long>> byDimension = new HashMap<>();
		jdbc.query(sql, new MapSqlParameterSource("from", utc(windowStart)), rs -> {
			byDimension.computeIfAbsent(rs.getString("dim"), d -> new HashMap<>()).put(rs.getString("k"), rs.getLong("n"));
		});
		return new Breakdowns(byDimension.getOrDefault("status", Map.of()), byDimension.getOrDefault("priority", Map.of()),
				byDimension.getOrDefault("category", Map.of()));
	}

	/** One row per UTC day from {@code firstDay} for {@code days} days, zero where nothing happened. */
	List<DailyVolume> dailyVolume(LocalDate firstDay, int days) {
		Instant from = firstDay.atStartOfDay().toInstant(ZoneOffset.UTC);
		String sql = """
				select d.day,
				       coalesce(c.n, 0) as created_count,
				       coalesce(r.n, 0) as resolved_count
				from (select cast(:first_day as date) + g as day from generate_series(0, :last_offset) as g) d
				left join (select cast((created_at at time zone 'UTC') as date) as day, count(*) as n
				           from incidents where created_at >= :from group by 1) c on c.day = d.day
				left join (select cast((resolved_at at time zone 'UTC') as date) as day, count(*) as n
				           from incidents where resolved_at >= :from group by 1) r on r.day = d.day
				order by d.day""";
		MapSqlParameterSource params = new MapSqlParameterSource()
				.addValue("first_day", firstDay)
				.addValue("last_offset", days - 1)
				.addValue("from", utc(from));
		return jdbc.query(sql, params, (rs, i) -> new DailyVolume(rs.getObject("day", LocalDate.class).toString(),
				rs.getLong("created_count"), rs.getLong("resolved_count")));
	}

	/** Every active staff member, including those with nothing assigned (left join), busiest first. */
	List<AgentWorkload> agentWorkload() {
		String sql = """
				select u.id, u.full_name, u.email, count(i.id) as open_count
				from users u
				left join incidents i on i.assignee_id = u.id and i.%s
				where u.active and u.role in ('ADMIN', 'AGENT')
				group by u.id, u.full_name, u.email
				order by open_count desc, u.full_name, u.id""".formatted(OPEN);
		return jdbc.query(sql, (rs, i) -> new AgentWorkload(
				new UserRef(rs.getLong("id"), rs.getString("full_name"), rs.getString("email")), rs.getLong("open_count")));
	}

	private static MapSqlParameterSource params(Instant now, Instant windowStart) {
		return new MapSqlParameterSource().addValue("now", utc(now)).addValue("from", utc(windowStart));
	}

	private static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

	private static Double nullableDouble(ResultSet rs, String column) throws SQLException {
		double value = rs.getDouble(column);
		return rs.wasNull() ? null : value;
	}
}
