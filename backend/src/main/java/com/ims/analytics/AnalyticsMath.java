package com.ims.analytics;

import java.util.LinkedHashMap;
import java.util.Map;

/** Small pure helpers for turning SQL aggregates into the contract's values. */
final class AnalyticsMath {

	private AnalyticsMath() {
	}

	/** {@code part / total * 100} rounded to one decimal, or null when there is nothing to divide by. */
	static Double percent(long part, long total) {
		return total <= 0 ? null : round1(part * 100.0 / total);
	}

	/** Seconds to minutes, rounded to one decimal; null stays null (SQL avg over zero rows). */
	static Double secondsToMinutes(Double seconds) {
		return seconds == null ? null : round1(seconds / 60.0);
	}

	static double round1(double value) {
		return Math.round(value * 10.0) / 10.0;
	}

	/**
	 * A map with one entry per constant of the enum (in declaration order), zero for the ones SQL did not return.
	 * A LinkedHashMap rather than an EnumMap: it round-trips through the Redis cache's JSON without special handling.
	 */
	static <E extends Enum<E>> Map<E, Long> zeroFilled(Class<E> type, Map<String, Long> counts) {
		Map<E, Long> filled = new LinkedHashMap<>();
		for (E constant : type.getEnumConstants()) {
			filled.put(constant, counts.getOrDefault(constant.name(), 0L));
		}
		return filled;
	}
}
