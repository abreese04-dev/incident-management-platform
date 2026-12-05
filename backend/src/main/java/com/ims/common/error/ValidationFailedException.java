package com.ims.common.error;

import java.util.List;

import org.springframework.http.HttpStatus;

/** For rules that bean validation cannot express (for example a field required only for one transition). */
public class ValidationFailedException extends ApiException {

	public ValidationFailedException(String field, String message) {
		super(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", List.of(new FieldViolation(field, message)));
	}
}
