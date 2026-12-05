package com.ims.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import com.ims.common.config.ImsProperties;

/** The real JwtConfig against real property binding, no Docker: startup must fail for an unusable secret. */
class JwtConfigTest {

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties(ImsProperties.class)
	static class Props {
	}

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withUserConfiguration(Props.class, JwtConfig.class);

	private static final String COMPOSE = "local-dev-only-secret-change-me-0123456789abcdef";

	@Test
	void startsWithARealSecret() {
		runner.withPropertyValues("ims.jwt.secret=q7Zs0m4XvK1pL9aT3wYb8nRfU2cHdE5jGxOiVtPyA6M=")
				.run(ctx -> assertThat(ctx).hasNotFailed().hasSingleBean(JwtDecoder.class));
	}

	@Test
	void failsToStartWithoutASecret() {
		runner.run(ctx -> assertThat(ctx).hasFailed().getFailure().rootCause()
				.hasMessageContaining("ims.jwt.secret is not set").hasMessageContaining("IMS_JWT_SECRET"));
		// the empty default of application.yml (${IMS_JWT_SECRET:}) counts as missing too
		runner.withPropertyValues("ims.jwt.secret=").run(ctx -> assertThat(ctx).hasFailed());
	}

	@Test
	void failsToStartWithAShortSecret() {
		runner.withPropertyValues("ims.jwt.secret=too-short")
				.run(ctx -> assertThat(ctx).hasFailed().getFailure().rootCause().hasMessageContaining("at least 32 bytes"));
	}

	@Test
	void failsToStartWithAPlaceholderSecretAndNoDevelopmentProfile() {
		runner.withPropertyValues("ims.jwt.secret=" + COMPOSE)
				.run(ctx -> assertThat(ctx).hasFailed().getFailure().rootCause().hasMessageContaining("placeholder"));
	}

	@Test
	void aPlaceholderSecretStartsWithTheDevOrDemoProfile() {
		for (String profile : new String[] { "dev", "demo", "test" }) {
			runner.withPropertyValues("ims.jwt.secret=" + COMPOSE)
					.withInitializer(ctx -> ctx.getEnvironment().setActiveProfiles(profile))
					.run(ctx -> assertThat(ctx).hasNotFailed());
		}
	}

	@Test
	void aPlaceholderSecretStartsWithTheExplicitInsecureFlagForTheLocalComposeStack() {
		runner.withPropertyValues("ims.jwt.secret=" + COMPOSE, "ims.jwt.allow-insecure-secret=true")
				.run(ctx -> assertThat(ctx).hasNotFailed());
	}
}
