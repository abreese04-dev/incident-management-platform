package com.ims.incident;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IncidentRepository extends JpaRepository<Incident, Long>, JpaSpecificationExecutor<Incident> {

	/** Reporter and assignee are always rendered, so fetch them in the same query (no N+1). */
	@EntityGraph(attributePaths = { "reporter", "assignee" })
	Optional<Incident> findWithPeopleById(Long id);

	/**
	 * SLA scanner candidates: active, not yet flagged, resolution overdue or (no first response and response overdue).
	 * Oldest resolution deadline first so the most overdue rows are handled first when more than one page is due.
	 */
	@Query("""
			select i from Incident i
			where i.status in (com.ims.incident.Status.OPEN, com.ims.incident.Status.IN_PROGRESS, com.ims.incident.Status.ON_HOLD)
			  and i.slaBreached = false
			  and (i.resolutionDueAt < :now or (i.firstResponseAt is null and i.responseDueAt < :now))
			order by i.resolutionDueAt asc, i.id asc""")
	List<Incident> findSlaBreachCandidates(@Param("now") Instant now, Pageable limit);

	/**
	 * Records the first response without touching {@code version}: a bulk update bypasses the entity's optimistic lock,
	 * so a staff comment can never fail with STALE_VERSION because somebody else edited the incident meanwhile. The
	 * {@code is null} condition makes it a compare-and-set (exactly one caller wins: returns 1). Pending changes are
	 * flushed first; the caller must refresh a managed copy of the incident afterwards.
	 */
	@Modifying(flushAutomatically = true)
	@Query("update Incident i set i.firstResponseAt = :now, i.updatedAt = :now where i.id = :id and i.firstResponseAt is null")
	int markFirstResponse(@Param("id") long id, @Param("now") Instant now);

	/**
	 * Transaction-scoped advisory lock: true for exactly one transaction at a time across all instances; it is
	 * released automatically at commit or rollback, so a crashed scanner can never leave it held.
	 */
	@Query(value = "select pg_try_advisory_xact_lock(:key)", nativeQuery = true)
	boolean tryAdvisoryXactLock(@Param("key") long key);

	/** To-one fetch join: pagination stays in SQL, and Spring Data issues a separate count query. */
	@Override
	@EntityGraph(attributePaths = { "reporter", "assignee" })
	Page<Incident> findAll(Specification<Incident> spec, Pageable pageable);
}
