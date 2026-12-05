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
		@DefaultValue("local") String instanceId) {

	public record Jwt(String secret, @DefaultValue("15m") Duration accessTtl) {
	}

	public record Auth(@DefaultValue("7d") Duration refreshTtl, @DefaultValue("false") boolean cookieSecure) {
	}

	public record Cache(@DefaultValue("10m") Duration defaultTtl, @DefaultValue Map<String, Duration> ttls) {
	}

	public record Sla(@DefaultValue("true") boolean scannerEnabled, @DefaultValue("60s") Duration scanInterval) {
	}

	/** Extra origins (patterns such as {@code http://localhost:4200}) allowed to open a WebSocket besides same-origin. */
	public record Websocket(@DefaultValue List<String> allowedOriginPatterns) {
	}
}
