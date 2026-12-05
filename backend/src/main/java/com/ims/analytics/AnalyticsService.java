package com.ims.analytics;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ims.analytics.AnalyticsQueries.Breakdowns;
import com.ims.analytics.AnalyticsQueries.Totals;
import com.ims.incident.Category;
import com.ims.incident.Priority;
import com.ims.incident.Status;

/**
 * The window is the last {@code days} UTC calendar days including today, so {@code dailyVolume} has exactly
 * {@code days} entries and its sums equal {@code createdInWindow} / {@code resolvedInWindow}.
 *
 * <p>Cached 30 seconds per {@code days} value (ADR 8: a TTL, not evict-on-write, because the aggregates are the
 * most expensive reads and write traffic would keep emptying the cache).
 */
@Service
public class AnalyticsService {

	public static final String CACHE = "analytics";

	private final AnalyticsQueries queries;
	private final Clock clock;

	public AnalyticsService(AnalyticsQueries queries, Clock clock) {
		this.queries = queries;
		this.clock = clock;
	}

	@Cacheable(cacheNames = CACHE, key = "#days")
	@Transactional(readOnly = true) // one connection, so the four queries see a consistent moment
	public AnalyticsSummary summary(int days) {
		Instant now = Instant.now(clock);
		LocalDate today = now.atOffset(ZoneOffset.UTC).toLocalDate();
		LocalDate firstDay = today.minusDays(days - 1L);
		Instant windowStart = firstDay.atStartOfDay().toInstant(ZoneOffset.UTC);

		Totals t = queries.totals(now, windowStart);
		Breakdowns b = queries.breakdowns(windowStart);
		return new AnalyticsSummary(days, now, t.open(), t.unassigned(), t.breachedOpen(), t.createdInWindow(),
				t.resolvedInWindow(), AnalyticsMath.percent(t.resolvedWithinSla(), t.resolvedInWindow()),
				AnalyticsMath.secondsToMinutes(t.resolveSeconds()), AnalyticsMath.secondsToMinutes(t.respondSeconds()),
				AnalyticsMath.zeroFilled(Status.class, b.status()), AnalyticsMath.zeroFilled(Priority.class, b.priority()),
				AnalyticsMath.zeroFilled(Category.class, b.category()), queries.dailyVolume(firstDay, days),
				queries.agentWorkload());
	}
}
