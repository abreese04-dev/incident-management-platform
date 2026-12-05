package com.ims.common.error;

import java.util.List;

import org.springframework.http.HttpStatus;

/** Base for every error the API deliberately returns; {@link GlobalExceptionHandler} maps it to a ProblemDetail. */
public class ApiException extends RuntimeException {

	private final HttpStatus status;
	private final String code;
	private final List<FieldViolation> errors;

	public ApiException(HttpStatus status, String code, String message) {
		this(status, code, message, List.of());
	}

	public ApiException(HttpStatus status, String code, String message, List<FieldViolation> errors) {
		super(message);
		this.status = status;
		this.code = code;
		this.errors = List.copyOf(errors);
	}

	public HttpStatus getStatus() {
		return status;
	}

	public String getCode() {
		return code;
	}

	public List<FieldViolation> getErrors() {
		return errors;
	}

	/** Stack traces for expected client errors are noise; they are never logged. */
	@Override
	public synchronized Throwable fillInStackTrace() {
		return this;
	}
}
