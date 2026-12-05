package com.ims.sla;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.stream.Collectors;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ims.audit.AuditAction;
import com.ims.audit.AuditEntityType;
import com.ims.audit.AuditService;
import com.ims.auth.ActorGuard;
import com.ims.auth.CurrentUser;
import com.ims.common.error.BusinessRuleException;
import com.ims.common.error.NotFoundException;
import com.ims.incident.Priority;

@Service
public class SlaPolicyService {

	public static final String CACHE = "slaPolicies";

	private final SlaPolicyRepository repository;
	private final AuditService audit;
	private final Clock clock;
	private final ActorGuard actorGuard;

	public SlaPolicyService(SlaPolicyRepository repository, AuditService audit, Clock clock, ActorGuard actorGuard) {
		this.repository = repository;
		this.audit = audit;
		this.clock = clock;
		this.actorGuard = actorGuard;
	}

	/** Read on every incident create/priority change, changed almost never: cached in Redis. */
	@Cacheable(CACHE)
	@Transactional(readOnly = true)
	public List<SlaPolicyDto> findAll() {
		return repository.findAll().stream()
				.sorted(Comparator.comparing(SlaPolicy::getPriority))
				.map(SlaPolicyDto::from)
				// a plain ArrayList: JDK immutable list types do not round-trip through Jackson default typing
				.collect(Collectors.toCollection(ArrayList::new));
	}

	@CacheEvict(cacheNames = CACHE, allEntries = true)
	@Transactional
	public SlaPolicyDto update(Priority priority, UpdateSlaPolicyRequest req, CurrentUser actor) {
		actorGuard.requireActiveAdmin(actor);
		if (req.resolutionMinutes() < req.responseMinutes()) {
			throw new BusinessRuleException("resolutionMinutes must be greater than or equal to responseMinutes.");
		}
		SlaPolicy policy = repository.findById(priority).orElseThrow(() -> NotFoundException.of("SLA policy", priority));
		SlaPolicyDto before = SlaPolicyDto.from(policy);
		policy.update(req.responseMinutes(), req.resolutionMinutes(), Instant.now(clock));
		repository.flush();

		Map<String, Object> details = new LinkedHashMap<>();
		details.put("priority", priority.name());
		details.put("responseMinutes", List.of(before.responseMinutes(), req.responseMinutes()));
		details.put("resolutionMinutes", List.of(before.resolutionMinutes(), req.resolutionMinutes()));
		audit.record(actor.id(), AuditAction.SLA_POLICY_UPDATED, AuditEntityType.SLA_POLICY, priority.ordinal() + 1L, details);
		return SlaPolicyDto.from(policy);
	}
}
