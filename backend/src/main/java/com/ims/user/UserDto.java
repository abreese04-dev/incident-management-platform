package com.ims.user;

import java.time.Instant;

public record UserDto(long id, String email, String fullName, Role role, boolean active, Instant createdAt) {

	public static UserDto from(User u) {
		return new UserDto(u.getId(), u.getEmail(), u.getFullName(), u.getRole(), u.isActive(), u.getCreatedAt());
	}
}
