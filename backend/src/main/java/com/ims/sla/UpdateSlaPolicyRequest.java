package com.ims.sla;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** Bounds: response 1 minute to 7 days, resolution 1 minute to 30 days (a visitor must not be able to set 0 or years). */
public record UpdateSlaPolicyRequest(
		@NotNull @Min(1) @Max(MAX_RESPONSE_MINUTES) Integer responseMinutes,
		@NotNull @Min(1) @Max(MAX_RESOLUTION_MINUTES) Integer resolutionMinutes) {

	public static final int MAX_RESPONSE_MINUTES = 10_080;
	public static final int MAX_RESOLUTION_MINUTES = 43_200;
}
