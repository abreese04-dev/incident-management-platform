package com.ims.sla;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ims.audit.AuditAction;
import com.ims.audit.AuditEntityType;
import com.ims.audit.AuditService;
import com.ims.incident.Incident;
import com.ims.incident.IncidentRepository;
import com.ims.incident.event.IncidentDomainEvent;

/**
 * Flags incidents whose SLA deadline has passed (ADR 10). One call is one transaction that begins with a
 * transaction-scoped Postgres advisory lock, so with several backend instances exactly one scans per tick and no
 * extra dependency (ShedLock, Quartz) is needed. The lock is released by the commit or rollback itself.
 *
 * <p><b>Concurrent edits.</b> Each flagged incident is saved with its {@code @Version}. If an agent changes the same
 * row between the scanner's read and its write, Hibernate throws an optimistic-lock failure and the whole scan
 * transaction rolls back (audit rows, notifications and events with it). That is intentional and safe: nothing was
 * committed, the candidate predicate is still true, and the next tick picks the rows up again. Retrying inside the
 * transaction would only re-read the same contended row; skipping just that row would need a savepoint per incident
 * for a case that is rare and self-healing within one interval.
 */
@Service
public class SlaScanner {

	/** Arbitrary but fixed 64-bit key identifying "the SLA scan" among this database's advisory locks ("IMSSLA"). */
	public static final long ADVISORY_LOCK_KEY = 0x494D53534C41L;
	public static final int BATCH_SIZE = 200;

	private static final Logger log = LoggerFactory.getLogger(SlaScanner.class);

	private final IncidentRepository incidents;
	private final AuditService audit;
	private final ApplicationEventPublisher events;
	private final Clock clock;

	public SlaScanner(IncidentRepository incidents, AuditService audit, ApplicationEventPublisher events, Clock clock) {
		this.incidents = incidents;
		this.audit = audit;
		this.events = events;
		this.clock = clock;
	}

	/**
	 * @return how many incidents were flagged; 0 when there was nothing to do or another instance holds the lock
	 */
	@Transactional
	public int scan() {
		if (!incidents.tryAdvisoryXactLock(ADVISORY_LOCK_KEY)) {
			log.debug("SLA scan skipped: another instance holds the advisory lock");
			return 0;
		}
		// the injected Clock (not the database's now()) keeps the scan deterministic in tests
		Instant now = Instant.now(clock);
		List<Incident> candidates = incidents.findSlaBreachCandidates(now, PageRequest.of(0, BATCH_SIZE));
		int flagged = 0;
		for (Incident incident : candidates) {
			Optional<SlaBreach> breach = SlaBreach.classify(incident, now);
			if (breach.isEmpty()) {
				continue;
			}
			flag(incident, breach.get(), now);
			flagged++;
		}
		if (flagged > 0) {
			log.info("SLA scan flagged {} incident(s) as breached", flagged);
		}
		return flagged;
	}

	private void flag(Incident incident, SlaBreach breach, Instant now) {
		incident.markSlaBreached(now);
		incidents.saveAndFlush(incident); // bumps the version (and detects a concurrent edit) before the event is built

		Map<String, Object> details = new LinkedHashMap<>();
		details.put("breach", breach.type().name());
		details.put("dueAt", breach.dueAt().toString());
		audit.record(null, AuditAction.INCIDENT_SLA_BREACHED, AuditEntityType.INCIDENT, incident.getId(), details);
		events.publishEvent(IncidentDomainEvent.of(IncidentDomainEvent.Type.SLA_BREACHED, incident, null, now));
	}
}
