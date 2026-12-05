package com.ims.common.config;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param instanceId identifies this backend instance in metrics and in Redis relay envelopes (env IMS_INSTANCE_ID)
 */
@ConfigurationProperties("ims")
public record ImsProperties(
		@DefaultValue Jwt jwt,
		@DefaultValue Auth auth,
		@DefaultValue Cache cache,
		@DefaultValue Sla sla,
		@DefaultValue Websocket websocket,
		@DefaultValue Demo demo,
		@DefaultValue("local") String instanceId) {

	/**
	 * @param secret              HS256 signing key (env IMS_JWT_SECRET); there is deliberately no built-in default
	 * @param allowInsecureSecret accept a placeholder secret (one containing "change-me") without the dev, test or demo
	 *                            profile. Only for the local docker compose stack; never set it in production.
	 */
	public record Jwt(String secret, @DefaultValue("15m") Duration accessTtl,
			@DefaultValue("false") boolean allowInsecureSecret) {
	}

	/**
	 * @param refreshReuseGrace a refresh token that was <em>rotated</em> less than this long ago is answered with a plain
	 *                          401 when presented again (two tabs racing one refresh) instead of revoking the token family
	 */
	public record Auth(@DefaultValue("7d") Duration refreshTtl, @DefaultValue("false") boolean cookieSecure,
			@DefaultValue("10s") Duration refreshReuseGrace) {
	}

	public record Cache(@DefaultValue("10m") Duration defaultTtl, @DefaultValue Map<String, Duration> ttls) {
	}

	public record Sla(@DefaultValue("true") boolean scannerEnabled, @DefaultValue("60s") Duration scanInterval) {
	}

	/** Extra origins (patterns such as {@code http://localhost:4200}) allowed to open a WebSocket besides same-origin. */
	public record Websocket(@DefaultValue List<String> allowedOriginPatterns) {
	}

	/** @param protectedEmails accounts that cannot be modified through PATCH /api/users (public demo); empty by default */
	public record Demo(@DefaultValue List<String> protectedEmails) {
	}
}
