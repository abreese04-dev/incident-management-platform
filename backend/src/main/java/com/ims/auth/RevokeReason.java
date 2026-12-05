package com.ims.auth;

/** Why a refresh token row was revoked; stored in {@code refresh_tokens.revoked_reason}. */
public enum RevokeReason {
	/** Replaced by its successor in a normal refresh. The only reason that gets a reuse grace period. */
	ROTATED,
	LOGOUT,
	/** A retired token was presented again (outside the grace period): the family was revoked as stolen. */
	REUSE,
	/** The account was deactivated. */
	DEACTIVATED
}
