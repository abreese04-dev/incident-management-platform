package com.ims.analytics;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ims.common.error.ValidationFailedException;

@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {

	static final int MIN_DAYS = 1;
	static final int MAX_DAYS = 365;

	private final AnalyticsService service;

	public AnalyticsController(AnalyticsService service) {
		this.service = service;
	}

	@GetMapping("/summary")
	@PreAuthorize("hasAnyRole('ADMIN','AGENT')")
	public AnalyticsSummary summary(@RequestParam(defaultValue = "30") int days) {
		// checked here (not with @Min/@Max) so that authorization is always decided first: a requester gets 403, never 400
		if (days < MIN_DAYS || days > MAX_DAYS) {
			throw new ValidationFailedException("days", "must be between " + MIN_DAYS + " and " + MAX_DAYS);
		}
		return service.summary(days);
	}
}
