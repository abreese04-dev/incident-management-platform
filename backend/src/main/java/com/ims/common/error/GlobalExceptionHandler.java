package com.ims.common.error;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Maps every failure to the contract's ProblemDetail. Extends {@link ResponseEntityExceptionHandler} so that the
 * framework's own exceptions (405, 415, 404 for unknown paths, ...) share the same body shape.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

	@ExceptionHandler(ApiException.class)
	ResponseEntity<Object> handleApi(ApiException ex, HttpServletRequest request) {
		return respond(ex.getStatus(), ex.getCode(), ex.getMessage(), request.getRequestURI(), ex.getErrors());
	}

	@ExceptionHandler(OptimisticLockingFailureException.class)
	ResponseEntity<Object> handleOptimisticLock(OptimisticLockingFailureException ex, HttpServletRequest request) {
		ConflictException stale = ConflictException.staleVersion();
		return respond(stale.getStatus(), stale.getCode(), stale.getMessage(), request.getRequestURI(), List.of());
	}

	@ExceptionHandler(ConstraintViolationException.class)
	ResponseEntity<Object> handleConstraintViolation(ConstraintViolationException ex, HttpServletRequest request) {
		List<FieldViolation> errors = new ArrayList<>();
		for (ConstraintViolation<?> v : ex.getConstraintViolations()) {
			errors.add(new FieldViolation(leafName(v.getPropertyPath()), v.getMessage()));
		}
		return respond(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", request.getRequestURI(), errors);
	}

	// Security exceptions normally never reach here (the filter chain handles them), except method-security denials
	// thrown from inside controllers. Without these explicit handlers the catch-all below would turn them into 500s.
	@ExceptionHandler(AccessDeniedException.class)
	ResponseEntity<Object> handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
		return respond(HttpStatus.FORBIDDEN, "FORBIDDEN", "You do not have permission to perform this action.",
				request.getRequestURI(), List.of());
	}

	@ExceptionHandler(AuthenticationException.class)
	ResponseEntity<Object> handleAuthentication(AuthenticationException ex, HttpServletRequest request) {
		return respond(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication is required.",
				request.getRequestURI(), List.of());
	}

	@ExceptionHandler(Exception.class)
	ResponseEntity<Object> handleUnexpected(Exception ex, HttpServletRequest request) {
		log.error("Unhandled exception on {} {}", request.getMethod(), request.getRequestURI(), ex);
		return respond(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
				"An unexpected error occurred. Quote the request id when reporting it.", request.getRequestURI(), List.of());
	}

	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex, HttpHeaders headers,
			HttpStatusCode status, WebRequest request) {
		List<FieldViolation> errors = new ArrayList<>();
		ex.getBindingResult().getFieldErrors()
				.forEach(e -> errors.add(new FieldViolation(e.getField(), e.getDefaultMessage())));
		ex.getBindingResult().getGlobalErrors()
				.forEach(e -> errors.add(new FieldViolation(e.getObjectName(), e.getDefaultMessage())));
		return respond(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", path(request), errors);
	}

	@Override
	protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		List<FieldViolation> errors = new ArrayList<>();
		ex.getParameterValidationResults().forEach(result -> {
			String name = result.getMethodParameter().getParameterName();
			result.getResolvableErrors().forEach(e -> errors.add(new FieldViolation(name, e.getDefaultMessage())));
		});
		return respond(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", path(request), errors);
	}

	@Override
	protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex, HttpHeaders headers,
			HttpStatusCode status, WebRequest request) {
		return respond(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "Malformed or unreadable request body.", path(request), List.of());
	}

	@Override
	protected ResponseEntity<Object> handleMissingServletRequestParameter(MissingServletRequestParameterException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		return respond(HttpStatus.BAD_REQUEST, "BAD_REQUEST",
				"Required parameter '" + ex.getParameterName() + "' is missing.", path(request), List.of());
	}

	@Override
	protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex, HttpHeaders headers,
			HttpStatusCode status, WebRequest request) {
		String name = ex.getPropertyName() != null ? ex.getPropertyName() : "parameter";
		return respond(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "Invalid value for '" + name + "'.", path(request), List.of());
	}

	/** Remaining framework exceptions (404, 405, 415, ...): keep the base body, add code and requestId. */
	@Override
	protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
			HttpStatusCode statusCode, WebRequest request) {
		HttpStatus status = HttpStatus.resolve(statusCode.value());
		if (status != null && status.is5xxServerError()) {
			log.error("Framework exception on {}", path(request), ex);
		}
		String detail = body instanceof ProblemDetail pd && pd.getDetail() != null ? pd.getDetail() : ex.getMessage();
		return respond(statusCode, defaultCode(statusCode), detail, path(request), List.of(), headers);
	}

	private static String defaultCode(HttpStatusCode status) {
		if (status.value() == 400) {
			return "BAD_REQUEST";
		}
		HttpStatus resolved = HttpStatus.resolve(status.value());
		return resolved == null ? "ERROR" : resolved.name().toUpperCase(Locale.ROOT);
	}

	private static ResponseEntity<Object> respond(HttpStatusCode status, String code, String detail, String instance,
			List<FieldViolation> errors) {
		return respond(status, code, detail, instance, errors, HttpHeaders.EMPTY);
	}

	private static ResponseEntity<Object> respond(HttpStatusCode status, String code, String detail, String instance,
			List<FieldViolation> errors, HttpHeaders headers) {
		return ResponseEntity.status(status)
				.headers(h -> h.addAll(headers))
				.contentType(MediaType.APPLICATION_PROBLEM_JSON)
				.body(Problems.body(status, code, detail, instance, errors));
	}

	private static String path(WebRequest request) {
		return request instanceof ServletWebRequest swr ? swr.getRequest().getRequestURI() : null;
	}

	private static String leafName(Path path) {
		String last = null;
		for (Path.Node node : path) {
			last = node.getName();
		}
		return last;
	}
}
