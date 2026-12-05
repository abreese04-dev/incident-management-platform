package com.ims.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ims.common.config.ImsProperties;
import com.ims.common.error.ApiException;
import com.ims.common.error.UnauthenticatedException;
import com.ims.user.User;
import com.ims.user.UserRepository;

/**
 * Opaque refresh tokens with rotation and reuse detection. Only the SHA-256 hash is persisted. Every login starts
 * a token family; each refresh retires the presented token and issues a successor in the same family. Presenting a
 * token that was already retired means it leaked, so the whole family is revoked. The exception is a token that was
 * rotated only moments ago ({@code ims.auth.refresh-reuse-grace}): that is a client racing itself (two tabs, a reload
 * during a refresh) and just gets a 401 without touching the family.
 */
@Service
public class RefreshTokenService {

	private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);
	private static final SecureRandom RANDOM = new SecureRandom();

	public record Issued(String token, Instant expiresAt) {
	}

	public record Rotation(User user, Issued issued) {
	}

	private final RefreshTokenRepository tokens;
	private final UserRepository users;
	private final ImsProperties props;
	private final Clock clock;

	public RefreshTokenService(RefreshTokenRepository tokens, UserRepository users, ImsProperties props, Clock clock) {
		this.tokens = tokens;
		this.users = users;
		this.props = props;
		this.clock = clock;
	}

	@Transactional
	public Issued startFamily(long userId) {
		return issue(userId, UUID.randomUUID());
	}

	/**
	 * noRollbackFor is essential: the family revocation performed just before throwing must be committed, otherwise
	 * reuse detection would silently undo itself.
	 */
	@Transactional(noRollbackFor = ApiException.class)
	public Rotation rotate(String rawToken) {
		Instant now = Instant.now(clock);
		RefreshToken current = tokens.findByTokenHash(hash(rawToken))
				.orElseThrow(() -> new UnauthenticatedException("Invalid refresh token."));

		if (current.isRevoked()) {
			if (isWithinRotationGrace(current, now)) {
				// Two requests raced one refresh (two tabs, or a reload before the first response was stored). The
				// loser only gets a 401: its cookie is stale, but the legitimate family stays valid.
				log.info("Refresh token of user {} presented again {} ms after its rotation; treated as a race, family {} kept",
						current.getUserId(), Duration.between(current.getRevokedAt(), now).toMillis(), current.getFamilyId());
				throw new UnauthenticatedException("Refresh token was already used.");
			}
			int revoked = tokens.revokeFamily(current.getFamilyId(), now, RevokeReason.REUSE);
			log.warn("Refresh token reuse detected for user {}; revoked {} token(s) of family {}", current.getUserId(),
					revoked, current.getFamilyId());
			throw new UnauthenticatedException("Refresh token was already used.");
		}
		if (!current.getExpiresAt().isAfter(now)) {
			throw new UnauthenticatedException("Refresh token expired.");
		}
		User user = users.findById(current.getUserId()).filter(User::isActive).orElse(null);
		if (user == null) {
			tokens.revokeFamily(current.getFamilyId(), now, RevokeReason.DEACTIVATED);
			throw new UnauthenticatedException("Account is disabled.");
		}

		current.revoke(now, RevokeReason.ROTATED);
		return new Rotation(user, issue(current.getUserId(), current.getFamilyId()));
	}

	/** Idempotent: unknown or already revoked tokens are ignored so logout never fails. */
	@Transactional
	public void revokeFamilyOf(String rawToken) {
		tokens.findByTokenHash(hash(rawToken))
				.ifPresent(t -> tokens.revokeFamily(t.getFamilyId(), Instant.now(clock), RevokeReason.LOGOUT));
	}

	/** Used when an account is deactivated. */
	@Transactional
	public void revokeAllForUser(long userId) {
		tokens.revokeAllForUser(userId, Instant.now(clock), RevokeReason.DEACTIVATED);
	}

	/** Only a token that was retired by a normal rotation, and only for a few seconds, counts as a benign race. */
	private boolean isWithinRotationGrace(RefreshToken token, Instant now) {
		return token.getRevokedReason() == RevokeReason.ROTATED
				&& now.isBefore(token.getRevokedAt().plus(props.auth().refreshReuseGrace()));
	}

	private Issued issue(long userId, UUID family) {
		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		Instant now = Instant.now(clock);
		Instant expiresAt = now.plus(props.auth().refreshTtl());
		tokens.save(new RefreshToken(userId, hash(raw), family, expiresAt, now));
		return new Issued(raw, expiresAt);
	}

	static String hash(String raw) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
