package com.ims.auth;

import java.util.Map;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ims.audit.AuditAction;
import com.ims.audit.AuditEntityType;
import com.ims.audit.AuditService;
import com.ims.auth.AuthDtos.AuthResponse;
import com.ims.auth.AuthDtos.LoginRequest;
import com.ims.auth.AuthDtos.RegisterRequest;
import com.ims.common.error.UnauthenticatedException;
import com.ims.common.metrics.ImsMetrics;
import com.ims.user.Role;
import com.ims.user.User;
import com.ims.user.UserDto;
import com.ims.user.UserRepository;
import com.ims.user.UserService;

@Service
public class AuthService {

	/** The refresh token travels only in the cookie, so it is returned beside (not inside) the JSON body. */
	public record Session(AuthResponse body, RefreshTokenService.Issued refreshToken) {
	}

	private final UserRepository users;
	private final UserService userService;
	private final PasswordEncoder encoder;
	private final AccessTokenService accessTokens;
	private final RefreshTokenService refreshTokens;
	private final AuditService audit;
	private final ImsMetrics metrics;
	private final String dummyHash;

	public AuthService(UserRepository users, UserService userService, PasswordEncoder encoder,
			AccessTokenService accessTokens, RefreshTokenService refreshTokens, AuditService audit, ImsMetrics metrics) {
		this.metrics = metrics;
		this.users = users;
		this.userService = userService;
		this.encoder = encoder;
		this.accessTokens = accessTokens;
		this.refreshTokens = refreshTokens;
		this.audit = audit;
		this.dummyHash = encoder.encode("not-a-real-password");
	}

	@Transactional
	public UserDto register(RegisterRequest req) {
		User user = userService.persistNew(req.email(), req.password(), req.fullName(), Role.REQUESTER);
		audit.record(user.getId(), AuditAction.USER_REGISTERED, AuditEntityType.USER, user.getId(),
				Map.of("email", user.getEmail()));
		return UserDto.from(user);
	}

	/**
	 * Deliberately not {@code @Transactional}: a BCrypt comparison takes ~100 ms of pure CPU and must not pin a
	 * database connection (a burst of logins would drain the pool). The user lookup and the token issuance each run in
	 * their own short transaction (the repository call and {@link RefreshTokenService#startFamily}). The entity is
	 * only read afterwards, and has no lazy associations.
	 */
	public Session login(LoginRequest req) {
		User user = users.findByEmail(req.email()).orElse(null);
		// Always run one BCrypt comparison so response time does not reveal whether the email exists.
		boolean passwordOk = encoder.matches(req.password(), user != null ? user.getPasswordHash() : dummyHash);
		if (user == null || !passwordOk) {
			metrics.login(false);
			throw new UnauthenticatedException("Invalid email or password.");
		}
		if (!user.isActive()) {
			metrics.login(false);
			throw new UnauthenticatedException("This account is disabled.");
		}
		Session session = session(user, refreshTokens.startFamily(user.getId()));
		metrics.login(true);
		return session;
	}

	@Transactional(noRollbackFor = com.ims.common.error.ApiException.class)
	public Session refresh(String rawRefreshToken) {
		if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
			throw new UnauthenticatedException("Missing refresh token.");
		}
		RefreshTokenService.Rotation rotation = refreshTokens.rotate(rawRefreshToken);
		return session(rotation.user(), rotation.issued());
	}

	@Transactional
	public void logout(String rawRefreshToken) {
		if (rawRefreshToken != null && !rawRefreshToken.isBlank()) {
			refreshTokens.revokeFamilyOf(rawRefreshToken);
		}
	}

	@Transactional(readOnly = true)
	public UserDto me(long userId) {
		return users.findById(userId).filter(User::isActive).map(UserDto::from)
				.orElseThrow(() -> new UnauthenticatedException("Account not found or disabled."));
	}

	private Session session(User user, RefreshTokenService.Issued refresh) {
		AccessTokenService.AccessToken access = accessTokens.issue(user);
		return new Session(new AuthResponse(access.value(), "Bearer", access.ttl().toSeconds(), UserDto.from(user)), refresh);
	}
}
