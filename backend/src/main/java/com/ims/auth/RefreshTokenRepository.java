package com.ims.auth;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

	/**
	 * Row lock: two concurrent refreshes with the same token are serialized, so the loser sees the winner's rotation
	 * (and is then handled by the reuse grace period) instead of both spending the token.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<RefreshToken> findByTokenHash(String tokenHash);

	/** Only revokes tokens that are still valid: already rotated or logged out rows keep their original reason. */
	@Modifying
	@Query("update RefreshToken t set t.revokedAt = :now, t.revokedReason = :reason where t.familyId = :familyId and t.revokedAt is null")
	int revokeFamily(@Param("familyId") UUID familyId, @Param("now") Instant now, @Param("reason") RevokeReason reason);

	@Modifying
	@Query("update RefreshToken t set t.revokedAt = :now, t.revokedReason = :reason where t.userId = :userId and t.revokedAt is null")
	int revokeAllForUser(@Param("userId") long userId, @Param("now") Instant now, @Param("reason") RevokeReason reason);
}
