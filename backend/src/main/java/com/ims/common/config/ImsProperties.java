package com.ims.common.config;

import java.time.Duration;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("ims")
public record ImsProperties(
		@DefaultValue Jwt jwt,
		@DefaultValue Auth auth,
		@DefaultValue Cache cache) {

	public record Jwt(String secret, @DefaultValue("15m") Duration accessTtl) {
	}

	public record Auth(@DefaultValue("7d") Duration refreshTtl, @DefaultValue("false") boolean cookieSecure) {
	}

	public record Cache(@DefaultValue("10m") Duration defaultTtl, @DefaultValue Map<String, Duration> ttls) {
	}
}
