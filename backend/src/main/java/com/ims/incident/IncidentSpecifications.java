package com.ims.incident;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;

import org.springframework.data.jpa.domain.Specification;

import com.ims.common.web.SearchPatterns;

public final class IncidentSpecifications {

	private IncidentSpecifications() {
	}

	/**
	 * Builds the list query. {@code f} must already be resolved against the caller (requesters pinned to their own
	 * reporterId, {@code mine} translated to an id), because this class knows nothing about security.
	 */
	public static Specification<Incident> matching(IncidentFilter f, Instant now) {
		return (root, query, cb) -> {
			List<Predicate> ps = new ArrayList<>();

			if (f.q() != null && !f.q().isBlank()) {
				// lower(col) LIKE ... matches the lower(col) gin_trgm_ops indexes of V1
				String pattern = SearchPatterns.contains(f.q());
				ps.add(cb.or(
						cb.like(cb.lower(root.get("title")), pattern, SearchPatterns.ESCAPE),
						cb.like(cb.lower(root.get("description")), pattern, SearchPatterns.ESCAPE)));
			}
			if (f.status() != null && !f.status().isEmpty()) {
				ps.add(root.get("status").in(f.status()));
			}
			if (f.priority() != null && !f.priority().isEmpty()) {
				ps.add(root.get("priority").in(f.priority()));
			}
			if (f.category() != null) {
				ps.add(cb.equal(root.get("category"), f.category()));
			}
			if (f.unassigned()) {
				ps.add(cb.isNull(root.get("assignee")));
			}
			else if (f.assigneeId() != null) {
				ps.add(cb.equal(root.get("assignee").get("id"), f.assigneeId()));
			}
			if (f.reporterId() != null) {
				ps.add(cb.equal(root.get("reporter").get("id"), f.reporterId()));
			}
			if (f.breached()) {
				// Mirrors SlaCalculator: an incident is breached when the flag is set, when an active one is past its
				// due date, or when a finished one was completed after its due date.
				Expression<Instant> completedAt = cb.coalesce(root.<Instant>get("resolvedAt"), root.<Instant>get("closedAt"));
				ps.add(cb.or(
						cb.isTrue(root.get("slaBreached")),
						cb.and(root.get("status").in(Status.ACTIVE), cb.lessThan(root.<Instant>get("resolutionDueAt"), now)),
						cb.and(cb.not(root.get("status").in(Status.ACTIVE)),
								cb.greaterThan(completedAt, root.<Instant>get("resolutionDueAt")))));
			}
			return cb.and(ps.toArray(Predicate[]::new));
		};
	}
}
