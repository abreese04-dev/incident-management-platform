package com.ims.user;

public record UserRef(long id, String fullName, String email) {

	public static UserRef from(User u) {
		return u == null ? null : new UserRef(u.getId(), u.getFullName(), u.getEmail());
	}
}
