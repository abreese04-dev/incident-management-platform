package com.ims.audit;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import jakarta.persistence.criteria.Predicate;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ims.common.web.SortSupport;

@Service
public class AuditQueryService {

	private static final Set<String> SORTABLE = Set.of("createdAt", "action", "entityType", "entityId");

	private final AuditEventRepository repository;

	public AuditQueryService(AuditEventRepository repository) {
		this.repository = repository;
	}

	public record Filter(AuditEntityType entityType, Long entityId, Long actorId, AuditAction action, Instant from, Instant to) {
	}

	@Transactional(readOnly = true)
	public Page<AuditEventDto> search(Filter f, Pageable pageable) {
		Pageable page = SortSupport.validated(pageable, SORTABLE, Sort.by(Sort.Direction.DESC, "createdAt"));
		Specification<AuditEvent> spec = (root, query, cb) -> {
			List<Predicate> ps = new ArrayList<>();
			if (f.entityType() != null) {
				ps.add(cb.equal(root.get("entityType"), f.entityType()));
			}
			if (f.entityId() != null) {
				ps.add(cb.equal(root.get("entityId"), f.entityId()));
			}
			if (f.actorId() != null) {
				ps.add(cb.equal(root.get("actorId"), f.actorId()));
			}
			if (f.action() != null) {
				ps.add(cb.equal(root.get("action"), f.action()));
			}
			if (f.from() != null) {
				ps.add(cb.greaterThanOrEqualTo(root.get("createdAt"), f.from()));
			}
			if (f.to() != null) {
				ps.add(cb.lessThanOrEqualTo(root.get("createdAt"), f.to()));
			}
			return cb.and(ps.toArray(Predicate[]::new));
		};
		return repository.findAll(spec, page).map(AuditEventDto::from);
	}

	@Transactional(readOnly = true)
	public List<AuditEventDto> historyOf(AuditEntityType type, long entityId) {
		return repository.findByEntityTypeAndEntityIdOrderByCreatedAtDescIdDesc(type, entityId).stream()
				.map(AuditEventDto::from).toList();
	}
}
