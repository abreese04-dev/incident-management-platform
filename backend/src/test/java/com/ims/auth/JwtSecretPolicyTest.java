package com.ims.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class JwtSecretPolicyTest {

	private static final String REAL = "q7Zs0m4XvK1pL9aT3wYb8nRfU2cHdE5jGxOiVtPyA6M=";
	private static final String COMPOSE = "local-dev-only-secret-change-me-0123456789abcdef";
	private static final String OLD_BUILT_IN = "dev-only-insecure-jwt-secret-change-me-0123456789";

	@Test
	void aRandomSecretIsAcceptedWithoutAnyProfileAndWithoutAWarning(CapturedOutput out) {
		assertThat(JwtSecretPolicy.validate(REAL, Set.of(), false)).isEqualTo(REAL.getBytes());
		assertThat(out).doesNotContain("INSECURE");
	}

	@Test
	void aMissingSecretFailsStartupWithAHelpfulMessageInEveryProfile() {
		for (Set<String> profiles : java.util.List.of(Set.<String>of(), Set.of("dev"), Set.of("test"), Set.of("demo"))) {
			for (String missing : new String[] { null, "", "   " }) {
				assertThatThrownBy(() -> JwtSecretPolicy.validate(missing, profiles, false))
						.isInstanceOf(IllegalStateException.class)
						.hasMessageContaining("IMS_JWT_SECRET")
						.hasMessageContaining("profiles=dev");
			}
		}
	}

	@Test
	void aSecretShorterThan32BytesIsRejected() {
		assertThatThrownBy(() -> JwtSecretPolicy.validate("short-secret", Set.of("dev"), true))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("at least 32 bytes");
		// 31 bytes
		assertThatThrownBy(() -> JwtSecretPolicy.validate("a".repeat(31), Set.of(), false))
				.isInstanceOf(IllegalStateException.class);
		// 16 characters but 32 bytes: the limit is in bytes
		assertThat(JwtSecretPolicy.validate("é".repeat(16), Set.of(), false)).hasSize(32);
	}

	@Test
	void placeholdersAreRejectedWithoutADevelopmentProfile() {
		for (String placeholder : new String[] { COMPOSE, OLD_BUILT_IN, "ChangeMe-ChangeMe-ChangeMe-ChangeMe-1234",
				"replace-me-replace-me-replace-me-replace-me", "dev-only-jwt-secret-not-for-production-0123456789abcdef" }) {
			assertThat(JwtSecretPolicy.isPlaceholder(placeholder)).as(placeholder).isTrue();
			assertThatThrownBy(() -> JwtSecretPolicy.validate(placeholder, Set.of(), false))
					.as(placeholder).isInstanceOf(IllegalStateException.class).hasMessageContaining("placeholder");
			assertThatThrownBy(() -> JwtSecretPolicy.validate(placeholder, Set.of("prod", "default"), false))
					.isInstanceOf(IllegalStateException.class);
		}
	}

	@Test
	void placeholdersAreAllowedInDevTestAndDemoProfilesWithALoudWarning(CapturedOutput out) {
		for (String profile : new String[] { "dev", "test", "demo" }) {
			assertThat(JwtSecretPolicy.validate(COMPOSE, Set.of("other", profile), false)).isNotEmpty();
		}
		assertThat(out).contains("INSECURE JWT SECRET");
	}

	@Test
	void theExplicitInsecureFlagAllowsAPlaceholderForTheLocalComposeStack(CapturedOutput out) {
		assertThat(JwtSecretPolicy.validate(COMPOSE, Set.of(), true)).isNotEmpty();
		assertThat(out).contains("INSECURE JWT SECRET");
	}

	@Test
	void theInsecureFlagDoesNotRescueAMissingOrShortSecret() {
		assertThatThrownBy(() -> JwtSecretPolicy.validate("", Set.of(), true)).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> JwtSecretPolicy.validate("change-me", Set.of(), true)).isInstanceOf(IllegalStateException.class);
	}
}
