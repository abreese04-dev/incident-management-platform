package com.ims.common.validation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class MaxUtf8BytesValidatorTest {

	record Sample(@MaxUtf8Bytes(72) String password) {
	}

	private static ValidatorFactory factory;
	private static Validator validator;

	@BeforeAll
	static void start() {
		factory = Validation.buildDefaultValidatorFactory();
		validator = factory.getValidator();
	}

	@AfterAll
	static void stop() {
		factory.close();
	}

	private Set<ConstraintViolation<Sample>> check(String value) {
		return validator.validate(new Sample(value));
	}

	@Test
	void countsBytesNotCharacters() {
		assertThat(check("x".repeat(72))).isEmpty();
		assertThat(check("x".repeat(73))).hasSize(1);
		// 36 two-byte characters = 72 bytes (fits), 37 = 74 bytes (too long although far below 72 characters)
		assertThat(check("é".repeat(36))).isEmpty();
		assertThat(check("é".repeat(37))).hasSize(1);
		assertThat(check("é".repeat(40))).hasSize(1);
	}

	@Test
	void countsFourByteCharactersCorrectly() {
		String emoji = new String(Character.toChars(0x1F600)); // 4 bytes in UTF-8, 2 UTF-16 units
		assertThat(check(emoji.repeat(18))).isEmpty();
		assertThat(check(emoji.repeat(19))).hasSize(1);
	}

	@Test
	void nullIsValidSoItCombinesWithNotBlank() {
		assertThat(check(null)).isEmpty();
	}

	@Test
	void theViolationMessageNamesTheLimit() {
		assertThat(check("x".repeat(100)).iterator().next().getMessage()).contains("72 bytes");
	}
}
