package com.ims.auth;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.ims.common.error.ForbiddenException;
import com.ims.user.Role;
import com.ims.user.UserRepository;

/**
 * Re-checks the acting user against the database for privileged mutations. The role in the access token can be up to
 * 15 minutes old, so a deactivated or demoted admin would otherwise keep (and could even restore) their privileges
 * until the token expires. Ordinary reads and incident work keep trusting the token (see ADR 15).
 */
@Component
public class ActorGuard {

	private final UserRepository users;

	public ActorGuard(UserRepository users) {
		this.users = users;
	}

	/** @throws ForbiddenException unless the caller currently exists, is active and has the ADMIN role in the database */
	@Transactional(readOnly = true)
	public void requireActiveAdmin(CurrentUser actor) {
		boolean ok = users.findById(actor.id()).filter(u -> u.isActive() && u.getRole() == Role.ADMIN).isPresent();
		if (!ok) {
			throw new ForbiddenException("This action requires an active administrator account.");
		}
	}
}
