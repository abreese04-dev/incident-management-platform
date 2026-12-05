package com.ims.audit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface AuditEventRepository extends JpaRepository<AuditEvent, Long>, JpaSpecificationExecutor<AuditEvent> {

	@Override
	@EntityGraph(attributePaths = "actor")
	Page<AuditEvent> findAll(Specification<AuditEvent> spec, Pageable pageable);

	@EntityGraph(attributePaths = "actor")
	java.util.List<AuditEvent> findByEntityTypeAndEntityIdOrderByCreatedAtDescIdDesc(AuditEntityType entityType, long entityId);
}
