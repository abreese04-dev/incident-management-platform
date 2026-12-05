package com.ims.common.error;

import jakarta.validation.constraints.Min;

import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Test-only endpoints that trigger error paths no real endpoint can reach (picked up by component scanning). */
final class ErrorProbeControllers {

	private ErrorProbeControllers() {
	}

	@RestController
	@RequestMapping("/api/test/probe")
	static class Probe {

		@GetMapping("/boom")
		String boom() {
			throw new IllegalStateException("secret internal detail: jdbc:postgresql://db/ims password=hunter2");
		}

		@GetMapping("/required")
		String required(@RequestParam String must) {
			return must;
		}

		/** Built-in method validation (no class-level @Validated): HandlerMethodValidationException. */
		@GetMapping("/min")
		String min(@RequestParam @Min(1) int n) {
			return "ok " + n;
		}
	}

	/** Class-level @Validated switches to AOP validation: ConstraintViolationException. */
	@RestController
	@Validated
	@RequestMapping("/api/test/validated")
	static class ValidatedProbe {

		@GetMapping("/min")
		String min(@RequestParam @Min(1) int n) {
			return "ok " + n;
		}
	}
}
