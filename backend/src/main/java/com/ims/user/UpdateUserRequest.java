package com.ims.user;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateUserRequest(
		@Size(max = 100) @Pattern(regexp = ".*\\S.*", message = "must not be blank") String fullName,
		Role role,
		Boolean active) {

	public UpdateUserRequest {
		fullName = fullName == null ? null : fullName.trim();
	}
}
