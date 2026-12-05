package com.ims.user;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.criteria.Predicate;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ims.audit.AuditAction;
import com.ims.audit.AuditEntityType;
import com.ims.audit.AuditService;
import com.ims.auth.ActorGuard;
import com.ims.auth.CurrentUser;
import com.ims.auth.RefreshTokenService;
import com.ims.common.config.ImsProperties;
import com.ims.common.error.BusinessRuleException;
import com.ims.common.error.ConflictException;
import com.ims.common.error.NotFoundException;
import com.ims.common.web.SearchPatterns;
import com.ims.common.web.SortSupport;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;

@Service
public class UserService {

	private static final Set<String> SORTABLE = Set.of("fullName", "email", "role", "createdAt");

	private final UserRepository users;
	private final PasswordEncoder encoder;
	private final AuditService audit;
	private final RefreshTokenService refreshTokens;
	private final Clock clock;
	private final ActorGuard actorGuard;
	private final Set<String> protectedEmails;

	public UserService(UserRepository users, PasswordEncoder encoder, AuditService audit,
			RefreshTokenService refreshTokens, Clock clock, ActorGuard actorGuard, ImsProperties props) {
		this.users = users;
		this.encoder = encoder;
		this.audit = audit;
		this.refreshTokens = refreshTokens;
		this.clock = clock;
		this.actorGuard = actorGuard;
		this.protectedEmails = props.demo().protectedEmails().stream().map(e -> e.trim().toLowerCase(Locale.ROOT))
				.collect(java.util.stream.Collectors.toUnmodifiableSet());
	}

	@Transactional(readOnly = true)
	public Page<UserDto> list(Role role, String q, Boolean active, Pageable pageable) {
		Pageable page = SortSupport.validated(pageable, SORTABLE, Sort.by(Sort.Direction.ASC, "fullName"));
		Specification<User> spec = (root, query, cb) -> {
			List<Predicate> ps = new ArrayList<>();
			if (role != null) {
				ps.add(cb.equal(root.get("role"), role));
			}
			if (active != null) {
				ps.add(cb.equal(root.get("active"), active));
			}
			if (q != null && !q.isBlank()) {
				String pattern = SearchPatterns.contains(q);
				ps.add(cb.or(
						cb.like(cb.lower(root.get("fullName")), pattern, SearchPatterns.ESCAPE),
						cb.like(cb.lower(root.get("email")), pattern, SearchPatterns.ESCAPE)));
			}
			return cb.and(ps.toArray(Predicate[]::new));
		};
		return users.findAll(spec, page).map(UserDto::from);
	}

	@Transactional(readOnly = true)
	public UserDto get(long id) {
		return users.findById(id).map(UserDto::from).orElseThrow(() -> NotFoundException.of("User", id));
	}

	/** Shared by self-registration and admin creation. The caller records the audit event it needs. */
	@Transactional
	public User persistNew(String email, String rawPassword, String fullName, Role role) {
		if (users.existsByEmail(email)) {
			throw emailTaken();
		}
		try {
			return users.saveAndFlush(new User(email, encoder.encode(rawPassword), fullName, role, Instant.now(clock)));
		}
		catch (DataIntegrityViolationException e) {
			// lost a race against a concurrent registration of the same address
			throw emailTaken();
		}
	}

	@Transactional
	public UserDto create(CreateUserRequest req, CurrentUser actor) {
		actorGuard.requireActiveAdmin(actor);
		User user = persistNew(req.email(), req.password(), req.fullName(), req.role());
		audit.record(actor.id(), AuditAction.USER_CREATED, AuditEntityType.USER, user.getId(),
				Map.of("email", user.getEmail(), "role", user.getRole().name()));
		return UserDto.from(user);
	}

	@Transactional
	public UserDto update(long id, UpdateUserRequest req, CurrentUser actor) {
		// the token's role can be 15 minutes old: a deactivated or demoted admin must not keep (or restore) privileges
		actorGuard.requireActiveAdmin(actor);
		User user = users.findById(id).orElseThrow(() -> NotFoundException.of("User", id));
		if (protectedEmails.contains(user.getEmail().toLowerCase(Locale.ROOT))) {
			throw new BusinessRuleException("Demo accounts cannot be modified.");
		}
		// Any self-change of role or active flag is refused (not only demotion or deactivation), so a user can never
		// grant themselves anything either. Only the display name may be edited on one's own account.
		boolean self = user.getId().equals(actor.id());
		if (self && (req.role() != null || req.active() != null)) {
			throw new BusinessRuleException("You cannot change your own role or active status.");
		}

		Map<String, Object> changes = new LinkedHashMap<>();
		if (req.fullName() != null && !req.fullName().equals(user.getFullName())) {
			changes.put("fullName", List.of(user.getFullName(), req.fullName()));
			user.setFullName(req.fullName());
		}
		if (req.role() != null && req.role() != user.getRole()) {
			changes.put("role", List.of(user.getRole().name(), req.role().name()));
			user.setRole(req.role());
		}
		boolean deactivated = false;
		if (req.active() != null && req.active() != user.isActive()) {
			changes.put("active", List.of(user.isActive(), req.active()));
			deactivated = !req.active();
			user.setActive(req.active());
		}
		if (!changes.isEmpty()) {
			user.touch(Instant.now(clock));
			users.flush();
			if (deactivated) {
				refreshTokens.revokeAllForUser(user.getId());
			}
			audit.record(actor.id(), AuditAction.USER_UPDATED, AuditEntityType.USER, user.getId(), Map.of("changes", changes));
		}
		return UserDto.from(user);
	}

	private static ConflictException emailTaken() {
		return new ConflictException("EMAIL_TAKEN", "A user with this email already exists.");
	}
}
