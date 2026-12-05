package com.ims.common.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;

import com.ims.incident.Incident;

class GlobalExceptionHandlerTest {

	private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
	private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/incidents/42/assign");

	@SuppressWarnings("unchecked")
	private static Map<String, Object> body(ResponseEntity<Object> response) {
		return (Map<String, Object>) response.getBody();
	}

	@Test
	void hibernateOptimisticLockFailuresMapToStaleVersion() {
		// the race that the version comparison in the service cannot see: another transaction commits between
		// our read and our flush, and Hibernate's @Version check fails
		ResponseEntity<Object> r = handler.handleOptimisticLock(new ObjectOptimisticLockingFailureException(Incident.class, 42L), request);

		assertThat(r.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
		assertThat(r.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(body(r)).containsEntry("code", "STALE_VERSION").containsEntry("status", 409)
				.containsEntry("type", "about:blank").containsEntry("title", "Conflict")
				.containsEntry("instance", "/api/incidents/42/assign");
		assertThat((String) body(r).get("detail")).contains("Reload");
	}

	@Test
	void apiExceptionsKeepTheirStatusCodeAndFieldErrors() {
		ApiException ex = new ValidationFailedException("resolutionNote", "must not be blank");
		ResponseEntity<Object> r = handler.handleApi(ex, request);

		assertThat(r.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
		assertThat(body(r)).containsEntry("code", "VALIDATION_FAILED");
		assertThat(body(r).get("errors")).isEqualTo(List.of(new FieldViolation("resolutionNote", "must not be blank")));
	}

	@Test
	void errorsAreOmittedWhenThereAreNone() {
		assertThat(body(handler.handleApi(new NotFoundException("x"), request))).doesNotContainKey("errors");
	}

	@Test
	void accessDeniedFromMethodSecurityIsA403NotA500() {
		ResponseEntity<Object> r = handler.handleAccessDenied(new AccessDeniedException("nope"), request);
		assertThat(r.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
		assertThat(body(r)).containsEntry("code", "FORBIDDEN");
	}

	@Test
	void unexpectedExceptionsAreGenericAndCarryTheRequestIdFromTheMdc() {
		MDC.put("requestId", "req-1");
		try {
			ResponseEntity<Object> r = handler.handleUnexpected(new IllegalStateException("db password is hunter2"), request);
			assertThat(r.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
			assertThat((String) body(r).get("detail")).doesNotContain("hunter2");
			assertThat(body(r)).containsEntry("code", "INTERNAL_ERROR").containsEntry("requestId", "req-1");
		}
		finally {
			MDC.remove("requestId");
		}
	}

	@Test
	void everyApiExceptionSubclassMapsToItsContractStatusAndCode() {
		assertThat(new NotFoundException("x")).extracting(ApiException::getStatus, ApiException::getCode)
				.containsExactly(HttpStatus.NOT_FOUND, "NOT_FOUND");
		assertThat(new ForbiddenException("x")).extracting(ApiException::getStatus, ApiException::getCode)
				.containsExactly(HttpStatus.FORBIDDEN, "FORBIDDEN");
		assertThat(new UnauthenticatedException("x")).extracting(ApiException::getStatus, ApiException::getCode)
				.containsExactly(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED");
		assertThat(new BusinessRuleException("x")).extracting(ApiException::getStatus, ApiException::getCode)
				.containsExactly(HttpStatus.UNPROCESSABLE_CONTENT, "BUSINESS_RULE");
		assertThat(new BadRequestException("x")).extracting(ApiException::getStatus, ApiException::getCode)
				.containsExactly(HttpStatus.BAD_REQUEST, "BAD_REQUEST");
		assertThat(ConflictException.staleVersion()).extracting(ApiException::getStatus, ApiException::getCode)
				.containsExactly(HttpStatus.CONFLICT, "STALE_VERSION");
	}
}
