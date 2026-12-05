package com.ims.user;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.ims.common.validation.MaxUtf8Bytes;

public record CreateUserRequest(
		@NotBlank @Email @Size(max = 254) String email,
		@NotBlank @Size(min = 8) @MaxUtf8Bytes(72) String password,
		@NotBlank @Size(max = 100) String fullName,
		@NotNull Role role) {

	public CreateUserRequest {
		email = Emails.normalize(email);
		fullName = fullName == null ? null : fullName.trim();
	}
}
