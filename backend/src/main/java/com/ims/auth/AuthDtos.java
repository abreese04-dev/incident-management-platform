package com.ims.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.ims.common.validation.MaxUtf8Bytes;
import com.ims.user.Emails;
import com.ims.user.UserDto;

public final class AuthDtos {

	private AuthDtos() {
	}

	public record RegisterRequest(
			@NotBlank @Email @Size(max = 254) String email,
			@NotBlank @Size(min = 8) @MaxUtf8Bytes(72) String password,
			@NotBlank @Size(max = 100) String fullName) {

		public RegisterRequest {
			email = Emails.normalize(email);
			fullName = fullName == null ? null : fullName.trim();
		}
	}

	public record LoginRequest(@NotBlank String email, @NotBlank @MaxUtf8Bytes(72) String password) {

		public LoginRequest {
			email = Emails.normalize(email);
		}
	}

	public record AuthResponse(String accessToken, String tokenType, long expiresIn, UserDto user) {
	}
}
