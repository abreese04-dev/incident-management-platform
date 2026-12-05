package com.ims.common.web;

import java.util.Locale;

public final class SearchPatterns {

	/** Escape character passed to {@code LIKE ... ESCAPE}; also PostgreSQL's default. */
	public static final char ESCAPE = '\\';

	private SearchPatterns() {
	}

	/**
	 * Turns user input into a case-insensitive "contains" pattern for {@code lower(col) LIKE :p ESCAPE '\'}.
	 * The wildcards {@code %} and {@code _} and the escape character itself are neutralised, so user input is
	 * never interpreted as a pattern.
	 */
	public static String contains(String input) {
		String lowered = input.trim().toLowerCase(Locale.ROOT);
		StringBuilder sb = new StringBuilder(lowered.length() + 2).append('%');
		for (int i = 0; i < lowered.length(); i++) {
			char c = lowered.charAt(i);
			if (c == '%' || c == '_' || c == ESCAPE) {
				sb.append(ESCAPE);
			}
			sb.append(c);
		}
		return sb.append('%').toString();
	}
}
