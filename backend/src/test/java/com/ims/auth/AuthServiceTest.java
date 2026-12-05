package com.ims.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;

import com.ims.audit.AuditService;
import com.ims.auth.AuthDtos.LoginRequest;
import com.ims.common.error.UnauthenticatedException;
import com.ims.common.metrics.ImsMetrics;
import com.ims.support.Fixtures;
import com.ims.user.Role;
import com.ims.user.User;
import com.ims.user.UserRepository;
import com.ims.user.UserService;

class AuthServiceTest {

	UserRepository users = mock(UserRepository.class);
	PasswordEncoder encoder = mock(PasswordEncoder.class);
	AccessTokenService accessTokens = mock(AccessTokenService.class);
	RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
	ImsMetrics metrics = mock(ImsMetrics.class);

	AuthService service() {
		when(encoder.encode(any())).thenReturn("dummy-hash");
		return new AuthService(users, mock(UserService.class), encoder, accessTokens, refreshTokens, mock(AuditService.class),
				metrics);
	}

	@Test
	void loginRunsNoTransactionSoBcryptNeverPinsADatabaseConnection() throws Exception {
		Method login = AuthService.class.getMethod("login", LoginRequest.class);

		assertThat(AnnotatedElementUtils.findMergedAnnotation(login, Transactional.class)).isNull();
		assertThat(AnnotatedElementUtils.findMergedAnnotation(AuthService.class, Transactional.class)).isNull();
	}

	@Test
	void anUnknownEmailStillPaysForOneBcryptComparisonAgainstTheDummyHash() {
		AuthService service = service();
		when(users.findByEmail("nobody@b.dev")).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.login(new LoginRequest("nobody@b.dev", "whatever1")))
				.isInstanceOf(UnauthenticatedException.class).hasMessage("Invalid email or password.");

		verify(encoder).matches("whatever1", "dummy-hash");
		verify(refreshTokens, never()).startFamily(org.mockito.ArgumentMatchers.anyLong());
	}

	@Test
	void aSuccessfulLoginStartsAFamilyAndIssuesAnAccessToken() {
		AuthService service = service();
		User user = Fixtures.user(5, Role.AGENT);
		when(users.findByEmail(eq("a@b.dev"))).thenReturn(Optional.of(user));
		when(encoder.matches("Passw0rd!", "hash")).thenReturn(true);
		when(refreshTokens.startFamily(5)).thenReturn(new RefreshTokenService.Issued("raw", Instant.now()));
		when(accessTokens.issue(user)).thenReturn(new AccessTokenService.AccessToken("jwt", Duration.ofMinutes(15)));

		AuthService.Session session = service.login(new LoginRequest("a@b.dev", "Passw0rd!"));

		assertThat(session.body().accessToken()).isEqualTo("jwt");
		assertThat(session.refreshToken().token()).isEqualTo("raw");
		verify(metrics).login(true);
	}
}
