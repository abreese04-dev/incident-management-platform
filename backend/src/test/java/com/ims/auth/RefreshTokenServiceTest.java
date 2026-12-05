package com.ims.auth;

import static com.ims.support.Fixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.annotation.Transactional;

import com.ims.common.error.ApiException;
import com.ims.common.error.UnauthenticatedException;
import com.ims.support.Fixtures;
import com.ims.user.Role;
import com.ims.user.User;
import com.ims.user.UserRepository;

@ExtendWith(MockitoExtension.class)
class RefreshTokenServiceTest {

	private static final Duration TTL = Duration.ofDays(7);
	private static final Duration GRACE = Duration.ofSeconds(10);

	@Mock
	RefreshTokenRepository tokens;
	@Mock
	UserRepository users;

	RefreshTokenService service;
	final User user = Fixtures.user(5, Role.AGENT);

	@BeforeEach
	void setUp() {
		service = new RefreshTokenService(tokens, users, Fixtures.props(GRACE, java.util.List.of()), Fixtures.clockAt(NOW));
	}

	/** A token that was rotated 30 s ago (outside the 10 s grace period) when {@code revoked}. */
	private RefreshToken stored(String raw, UUID family, boolean revoked, Duration expiresIn) {
		return revoked
				? stored(raw, family, RevokeReason.ROTATED, Duration.ofSeconds(30), expiresIn)
				: stored(raw, family, null, null, expiresIn);
	}

	private RefreshToken stored(String raw, UUID family, RevokeReason reason, Duration revokedAgo, Duration expiresIn) {
		RefreshToken t = new RefreshToken(5, RefreshTokenService.hash(raw), family, NOW.plus(expiresIn), NOW.minusSeconds(60));
		if (reason != null) {
			t.revoke(NOW.minus(revokedAgo), reason);
		}
		when(tokens.findByTokenHash(RefreshTokenService.hash(raw))).thenReturn(Optional.of(t));
		return t;
	}

	@Test
	void startFamilyStoresOnlyTheHashOfA256BitUrlSafeToken() {
		RefreshTokenService.Issued issued = service.startFamily(5);

		ArgumentCaptor<RefreshToken> saved = ArgumentCaptor.forClass(RefreshToken.class);
		verify(tokens).save(saved.capture());
		assertThat(issued.token()).matches("[A-Za-z0-9_-]{43}"); // 32 bytes, base64url without padding
		assertThat(saved.getValue().getTokenHash()).isEqualTo(RefreshTokenService.hash(issued.token()))
				.hasSize(64).isNotEqualTo(issued.token());
		assertThat(issued.expiresAt()).isEqualTo(NOW.plus(TTL));
		assertThat(saved.getValue().getFamilyId()).isNotNull();
	}

	@Test
	void everyIssuedTokenIsDifferent() {
		assertThat(service.startFamily(5).token()).isNotEqualTo(service.startFamily(5).token());
	}

	@Test
	void rotationRevokesTheOldTokenAndIssuesASuccessorInTheSameFamily() {
		UUID family = UUID.randomUUID();
		RefreshToken old = stored("old-token", family, false, Duration.ofDays(1));
		when(users.findById(5L)).thenReturn(Optional.of(user));

		RefreshTokenService.Rotation rotation = service.rotate("old-token");

		assertThat(old.isRevoked()).isTrue();
		assertThat(old.getRevokedAt()).isEqualTo(NOW);
		assertThat(old.getRevokedReason()).isEqualTo(RevokeReason.ROTATED);
		assertThat(rotation.user()).isSameAs(user);
		assertThat(rotation.issued().token()).isNotEqualTo("old-token");
		ArgumentCaptor<RefreshToken> successor = ArgumentCaptor.forClass(RefreshToken.class);
		verify(tokens).save(successor.capture());
		assertThat(successor.getValue().getFamilyId()).isEqualTo(family);
		assertThat(successor.getValue().isRevoked()).isFalse();
		verify(tokens, never()).revokeFamily(any(), any(), any());
	}

	@Test
	void unknownTokenIsRejected() {
		when(tokens.findByTokenHash(any())).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.rotate("nope")).isInstanceOf(UnauthenticatedException.class);
		verify(tokens, never()).save(any());
	}

	@Test
	void presentingAnAlreadyRotatedTokenRevokesTheWholeFamily() {
		UUID family = UUID.randomUUID();
		stored("stolen", family, true, Duration.ofDays(1));

		assertThatThrownBy(() -> service.rotate("stolen"))
				.isInstanceOf(UnauthenticatedException.class)
				.hasMessageContaining("already used");

		verify(tokens).revokeFamily(family, NOW, RevokeReason.REUSE);
		verify(tokens, never()).save(any());
	}

	@Test
	void presentingATokenRotatedWithinTheGracePeriodIs401ButKeepsTheFamily() {
		UUID family = UUID.randomUUID();
		stored("raced", family, RevokeReason.ROTATED, Duration.ofSeconds(3), Duration.ofDays(1));

		assertThatThrownBy(() -> service.rotate("raced")).isInstanceOf(UnauthenticatedException.class);

		verify(tokens, never()).revokeFamily(any(), any(), any());
		verify(tokens, never()).save(any());
	}

	@Test
	void theGracePeriodEndsExactlyAtTheConfiguredDuration() {
		UUID family = UUID.randomUUID();
		stored("edge", family, RevokeReason.ROTATED, GRACE.minusMillis(1), Duration.ofDays(1));
		assertThatThrownBy(() -> service.rotate("edge")).isInstanceOf(UnauthenticatedException.class);
		verify(tokens, never()).revokeFamily(any(), any(), any());

		UUID other = UUID.randomUUID();
		stored("late", other, RevokeReason.ROTATED, GRACE, Duration.ofDays(1));
		assertThatThrownBy(() -> service.rotate("late")).isInstanceOf(UnauthenticatedException.class);
		verify(tokens).revokeFamily(other, NOW, RevokeReason.REUSE);
	}

	@Test
	void aLoggedOutTokenGetsNoGraceEvenWhenPresentedImmediately() {
		UUID family = UUID.randomUUID();
		stored("out", family, RevokeReason.LOGOUT, Duration.ofSeconds(1), Duration.ofDays(1));

		assertThatThrownBy(() -> service.rotate("out")).isInstanceOf(UnauthenticatedException.class);

		verify(tokens).revokeFamily(family, NOW, RevokeReason.REUSE);
	}

	@Test
	void aTokenRevokedBeforeTheReasonColumnExistedGetsNoGrace() {
		UUID family = UUID.randomUUID();
		RefreshToken legacy = new RefreshToken(5, RefreshTokenService.hash("legacy"), family, NOW.plusSeconds(3600), NOW.minusSeconds(60));
		org.springframework.test.util.ReflectionTestUtils.setField(legacy, "revokedAt", NOW.minusSeconds(1));
		when(tokens.findByTokenHash(RefreshTokenService.hash("legacy"))).thenReturn(Optional.of(legacy));

		assertThatThrownBy(() -> service.rotate("legacy")).isInstanceOf(UnauthenticatedException.class);

		verify(tokens).revokeFamily(family, NOW, RevokeReason.REUSE);
	}

	@Test
	void reuseDetectionMustBeCommittedEvenThoughTheRequestFails() {
		// the exception that signals reuse would roll the transaction back and undo the family revocation
		// unless the rotate method opts out explicitly
		Transactional tx = org.springframework.core.annotation.AnnotationUtils
				.findAnnotation(findRotate(), Transactional.class);
		assertThat(tx).isNotNull();
		assertThat(tx.noRollbackFor()).contains(ApiException.class);
	}

	@Test
	void expiredTokenIsRejected() {
		stored("expired", UUID.randomUUID(), false, Duration.ofSeconds(-1));
		assertThatThrownBy(() -> service.rotate("expired"))
				.isInstanceOf(UnauthenticatedException.class)
				.hasMessageContaining("expired");
		verify(tokens, never()).save(any());
	}

	@Test
	void aTokenExpiringExactlyNowIsExpired() {
		stored("edge", UUID.randomUUID(), false, Duration.ZERO);
		assertThatThrownBy(() -> service.rotate("edge")).isInstanceOf(UnauthenticatedException.class);
	}

	@Test
	void disabledAccountCannotRefreshAndItsFamilyIsRevoked() {
		UUID family = UUID.randomUUID();
		stored("tok", family, false, Duration.ofDays(1));
		when(users.findById(5L)).thenReturn(Optional.of(Fixtures.user(5, Role.AGENT, false)));

		assertThatThrownBy(() -> service.rotate("tok")).isInstanceOf(UnauthenticatedException.class);

		verify(tokens).revokeFamily(eq(family), eq(NOW), eq(RevokeReason.DEACTIVATED));
		verify(tokens, never()).save(any());
	}

	@Test
	void logoutRevokesTheFamilyOfAKnownTokenAndIgnoresUnknownOnes() {
		UUID family = UUID.randomUUID();
		stored("known", family, false, Duration.ofDays(1));
		service.revokeFamilyOf("known");
		verify(tokens).revokeFamily(family, NOW, RevokeReason.LOGOUT);

		when(tokens.findByTokenHash(RefreshTokenService.hash("unknown"))).thenReturn(Optional.empty());
		service.revokeFamilyOf("unknown"); // must not throw
	}

	@Test
	void hashIsStableLowerCaseSha256Hex() {
		assertThat(RefreshTokenService.hash("abc"))
				.isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
	}

	private static java.lang.reflect.Method findRotate() {
		try {
			return RefreshTokenService.class.getMethod("rotate", String.class);
		}
		catch (NoSuchMethodException e) {
			throw new AssertionError(e);
		}
	}
}
