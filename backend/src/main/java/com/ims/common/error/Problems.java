package com.ims.common.error;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;

import com.ims.common.web.RequestIdFilter;

import tools.jackson.databind.ObjectMapper;

/**
 * Builds the contract's RFC 9457 problem body (type, title, status, detail, instance, code, errors[], requestId) for
 * both the MVC exception handler and the servlet-filter security handlers, so every error looks the same. A plain map
 * (rather than Spring's ProblemDetail) keeps {@code type: "about:blank"} in the output, as the contract shows.
 */
public final class Problems {

	private Problems() {
	}

	public static Map<String, Object> body(HttpStatusCode status, String code, String detail, String instance,
			List<FieldViolation> errors) {
		HttpStatus resolved = HttpStatus.resolve(status.value());
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("type", "about:blank");
		body.put("title", resolved != null ? resolved.getReasonPhrase() : "Error");
		body.put("status", status.value());
		body.put("detail", detail);
		body.put("instance", instance);
		body.put("code", code);
		if (errors != null && !errors.isEmpty()) {
			body.put("errors", errors);
		}
		String requestId = MDC.get(RequestIdFilter.MDC_KEY);
		if (requestId != null) {
			body.put("requestId", requestId);
		}
		return body;
	}

	/** Used by the security entry point / access-denied handler, which run outside the MVC message converters. */
	public static void write(HttpServletResponse response, ObjectMapper mapper, HttpStatus status, String code,
			String detail, String instance) throws IOException {
		response.setStatus(status.value());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		response.setCharacterEncoding("UTF-8");
		response.getWriter().write(mapper.writeValueAsString(body(status, code, detail, instance, List.of())));
	}
}
