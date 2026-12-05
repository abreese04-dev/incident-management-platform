package com.ims.user;

import static com.ims.support.Fixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.ims.audit.AuditService;
import com.ims.auth.ActorGuard;
import com.ims.auth.CurrentUser;
import com.ims.auth.RefreshTokenService;
import com.ims.common.error.BusinessRuleException;
import com.ims.common.error.ForbiddenException;
import com.ims.support.Fixtures;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

	@Mock
	UserRepository users;
	@Mock
	PasswordEncoder encoder;
	@Mock
	AuditService audit;
	@Mock
	RefreshTokenService refreshTokens;
	@Mock
	ActorGuard guard;

	UserService service;
	final CurrentUser admin = new CurrentUser(1, Role.ADMIN);

	@BeforeEach
	void setUp() {
		service = new UserService(users, encoder, audit, refreshTokens, Fixtures.clockAt(NOW), guard,
				Fixtures.props(Duration.ofSeconds(10), List.of("riley@ims.dev", "Admin@IMS.dev")));
	}

	private User existing(long id, Role role, String email) {
		User u = Fixtures.user(id, role);
		org.springframework.test.util.ReflectionTestUtils.setField(u, "email", email);
		when(users.findById(id)).thenReturn(Optional.of(u));
		return u;
	}

	@Test
	void adminMutationsAreCheckedAgainstTheDatabaseFirst() {
		doThrow(new ForbiddenException("no")).when(guard).requireActiveAdmin(admin);

		assertThatThrownBy(() -> service.update(2, new UpdateUserRequest(null, Role.AGENT, null), admin))
				.isInstanceOf(ForbiddenException.class);
		assertThatThrownBy(() -> service.create(new CreateUserRequest("a@b.dev", "Passw0rd!", "A", Role.AGENT), admin))
				.isInstanceOf(ForbiddenException.class);

		verifyNoInteractions(audit, refreshTokens);
		verify(users, never()).findById(any());
		verify(users, never()).saveAndFlush(any());
	}

	@Test
	void aSelfChangeOfRoleOrActiveIsRefusedInEveryDirection() {
		User self = existing(1, Role.ADMIN, "self@test.dev");

		for (UpdateUserRequest forbidden : List.of(
				new UpdateUserRequest(null, Role.AGENT, null), // demotion
				new UpdateUserRequest(null, Role.ADMIN, null), // restoring (or repeating) the role
				new UpdateUserRequest(null, null, false), // deactivation
				new UpdateUserRequest(null, null, true), // restoring after a deactivation
				new UpdateUserRequest("New Name", Role.ADMIN, true))) {
			assertThatThrownBy(() -> service.update(1, forbidden, admin)).isInstanceOf(BusinessRuleException.class);
		}
		assertThat(self.getRole()).isEqualTo(Role.ADMIN);
		assertThat(self.isActive()).isTrue();
		assertThat(self.getFullName()).isEqualTo("User 1");
		verifyNoInteractions(audit);
	}

	@Test
	void aSelfChangeOfTheNameIsStillAllowed() {
		User self = existing(1, Role.ADMIN, "self@test.dev");

		UserDto dto = service.update(1, new UpdateUserRequest("Renamed", null, null), admin);

		assertThat(dto.fullName()).isEqualTo("Renamed");
		assertThat(self.getFullName()).isEqualTo("Renamed");
	}

	@Test
	void protectedDemoAccountsCannotBeModifiedByAnyoneCaseInsensitively() {
		existing(2, Role.REQUESTER, "riley@ims.dev");
		existing(3, Role.ADMIN, "admin@ims.dev");

		assertThatThrownBy(() -> service.update(2, new UpdateUserRequest("Hacked", null, null), admin))
				.isInstanceOf(BusinessRuleException.class).hasMessage("Demo accounts cannot be modified.");
		assertThatThrownBy(() -> service.update(3, new UpdateUserRequest(null, null, false), admin))
				.isInstanceOf(BusinessRuleException.class).hasMessage("Demo accounts cannot be modified.");
		verifyNoInteractions(audit, refreshTokens);
	}

	@Test
	void otherAccountsAreStillEditableWhenDemoProtectionIsConfigured() {
		User other = existing(4, Role.AGENT, "someone.else@test.dev");

		UserDto dto = service.update(4, new UpdateUserRequest(null, Role.REQUESTER, null), admin);

		assertThat(dto.role()).isEqualTo(Role.REQUESTER);
		assertThat(other.getRole()).isEqualTo(Role.REQUESTER);
	}

	@Test
	void withoutConfigurationNothingIsProtected() {
		service = new UserService(users, encoder, audit, refreshTokens, Fixtures.clockAt(NOW), guard, Fixtures.props());
		existing(2, Role.REQUESTER, "riley@ims.dev");

		assertThat(service.update(2, new UpdateUserRequest("Renamed", null, null), admin).fullName()).isEqualTo("Renamed");
	}
}
