package com.ims.audit;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditService {

	private final AuditEventRepository repository;
	private final Clock clock;

	public AuditService(AuditEventRepository repository, Clock clock) {
		this.repository = repository;
		this.clock = clock;
	}

	/**
	 * MANDATORY on purpose: an audit row must be written in the same transaction as the change it describes, so it
	 * can neither be missing after a commit nor survive a rollback.
	 *
	 * @param actorId null for system actions (for example the SLA scanner)
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void record(Long actorId, AuditAction action, AuditEntityType entityType, long entityId,
			Map<String, Object> details) {
		repository.save(new AuditEvent(actorId, action, entityType, entityId,
				details == null ? Map.of() : details, Instant.now(clock)));
	}
}
