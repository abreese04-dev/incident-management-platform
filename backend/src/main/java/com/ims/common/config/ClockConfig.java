package com.ims.common.config;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class ClockConfig {

	/**
	 * Single time source for the whole app. Truncated to milliseconds so values returned from a mutation are
	 * identical to what Postgres (microsecond precision) hands back on the next read.
	 */
	@Bean
	public Clock clock() {
		return Clock.tick(Clock.system(ZoneOffset.UTC), Duration.ofMillis(1));
	}
}
