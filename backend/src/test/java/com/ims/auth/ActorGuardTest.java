package com.ims.auth;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.ims.common.error.ForbiddenException;
import com.ims.support.Fixtures;
import com.ims.user.Role;
import com.ims.user.UserRepository;

@ExtendWith(MockitoExtension.class)
class ActorGuardTest {

	@Mock
	UserRepository users;

	@Test
	void anActiveAdminInTheDatabasePasses() {
		when(users.findById(1L)).thenReturn(Optional.of(Fixtures.user(1, Role.ADMIN, true)));
		assertThatCode(() -> new ActorGuard(users).requireActiveAdmin(new CurrentUser(1, Role.ADMIN))).doesNotThrowAnyException();
	}

	@Test
	void aDeactivatedAdminIsForbiddenEvenWithAValidAdminToken() {
		when(users.findById(1L)).thenReturn(Optional.of(Fixtures.user(1, Role.ADMIN, false)));
		assertThatThrownBy(() -> new ActorGuard(users).requireActiveAdmin(new CurrentUser(1, Role.ADMIN)))
				.isInstanceOf(ForbiddenException.class);
	}

	@Test
	void aDemotedAdminIsForbiddenEvenWithAStaleAdminToken() {
		when(users.findById(1L)).thenReturn(Optional.of(Fixtures.user(1, Role.AGENT, true)));
		assertThatThrownBy(() -> new ActorGuard(users).requireActiveAdmin(new CurrentUser(1, Role.ADMIN)))
				.isInstanceOf(ForbiddenException.class);
	}

	@Test
	void aDeletedAccountIsForbidden() {
		when(users.findById(1L)).thenReturn(Optional.empty());
		assertThatThrownBy(() -> new ActorGuard(users).requireActiveAdmin(new CurrentUser(1, Role.ADMIN)))
				.isInstanceOf(ForbiddenException.class);
	}
}
