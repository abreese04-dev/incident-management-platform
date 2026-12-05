package com.ims.auth;

import org.springframework.security.oauth2.jwt.Jwt;

import com.ims.user.Role;

/** The authenticated caller, read from the access token (no database round trip). */
public record CurrentUser(long id, Role role) {

	public static final String ROLE_CLAIM = "role";

	public static CurrentUser of(Jwt jwt) {
		return new CurrentUser(Long.parseLong(jwt.getSubject()), Role.valueOf(jwt.getClaimAsString(ROLE_CLAIM)));
	}

	public boolean isStaff() {
		return role.isStaff();
	}

	public boolean isAdmin() {
		return role == Role.ADMIN;
	}
}
