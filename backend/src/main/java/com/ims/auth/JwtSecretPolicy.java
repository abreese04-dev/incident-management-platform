package com.ims.auth;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Startup check for the HS256 signing secret. A token-forging secret must never come from the code base, so there is
 * no built-in default and the application refuses to start when the secret is missing, too short, or a well known
 * placeholder, unless it runs under a development profile.
 */
final class JwtSecretPolicy {

	private static final Logger log = LoggerFactory.getLogger(JwtSecretPolicy.class);

	static final int MIN_BYTES = 32;

	/** Profiles in which placeholder secrets are tolerated (a loud WARN is logged). */
	static final Set<String> RELAXED_PROFILES = Set.of("dev", "test", "demo");

	/** Substrings (lower case) that mark a secret as a placeholder copied from docs, compose files or samples. */
	private static final List<String> PLACEHOLDER_MARKERS = List.of("change-me", "changeme", "change_me", "replace-me",
			"dev-only", "insecure", "not-for-production", "your-secret", "secret-here");

	private JwtSecretPolicy() {
	}

	static boolean isPlaceholder(String secret) {
		String lower = secret.toLowerCase(Locale.ROOT);
		return PLACEHOLDER_MARKERS.stream().anyMatch(lower::contains);
	}

	/**
	 * @throws IllegalStateException with an actionable message when the secret must not be used
	 */
	static byte[] validate(String secret, Set<String> activeProfiles, boolean allowInsecure) {
		if (secret == null || secret.isBlank()) {
			throw new IllegalStateException("ims.jwt.secret is not set. Set the IMS_JWT_SECRET environment variable to a "
					+ "random value of at least 32 bytes (for example `openssl rand -base64 48`), or run with "
					+ "-Dspring-boot.run.profiles=dev for local development.");
		}
		byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
		if (bytes.length < MIN_BYTES) {
			throw new IllegalStateException("ims.jwt.secret must be at least " + MIN_BYTES + " bytes for HS256 (got "
					+ bytes.length + "). Generate one with `openssl rand -base64 48`.");
		}
		if (isPlaceholder(secret)) {
			boolean relaxedProfile = activeProfiles.stream().anyMatch(RELAXED_PROFILES::contains);
			if (!relaxedProfile && !allowInsecure) {
				throw new IllegalStateException("ims.jwt.secret is a known placeholder and may only be used with the dev, "
						+ "test or demo profile. Set IMS_JWT_SECRET to a random value of at least 32 bytes "
						+ "(`openssl rand -base64 48`).");
			}
			log.warn("""

					**********************************************************************************
					* INSECURE JWT SECRET IN USE: ims.jwt.secret is a public placeholder, so anyone  *
					* can forge access tokens (including ADMIN). Acceptable for local development    *
					* and throwaway demos only. Set IMS_JWT_SECRET before exposing this anywhere.    *
					**********************************************************************************""");
		}
		return bytes;
	}
}
