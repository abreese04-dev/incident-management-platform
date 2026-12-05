package com.ims.sla;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record UpdateSlaPolicyRequest(
		@NotNull @Positive @Max(5_000_000) Integer responseMinutes,
		@NotNull @Positive @Max(5_000_000) Integer resolutionMinutes) {
}
