package com.ims.sla;

import static com.ims.support.Fixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.ims.incident.Incident;
import com.ims.incident.Status;
import com.ims.sla.SlaBreach.Type;
import com.ims.support.Fixtures;
import com.ims.user.Role;

class SlaBreachTest {

	private static final Instant RESPONSE_DUE = NOW.minusSeconds(600);
	private static final Instant RESOLUTION_DUE = NOW.plusSeconds(3600);

	/** Active incident, response deadline already passed, resolution deadline in an hour, no first response yet. */
	private static Incident incident() {
		Incident i = Fixtures.incident(1, Fixtures.user(10, Role.REQUESTER), 0);
		i.setDueDates(RESPONSE_DUE, RESOLUTION_DUE);
		return i;
	}

	@Test
	void missedResponseDeadlineWithoutFirstResponseIsAResponseBreach() {
		assertThat(SlaBreach.classify(incident(), NOW)).contains(new SlaBreach(Type.RESPONSE, RESPONSE_DUE));
	}

	@Test
	void missedResolutionDeadlineIsAResolutionBreach() {
		assertThat(SlaBreach.classify(incident(), RESOLUTION_DUE.plusSeconds(1)))
				.contains(new SlaBreach(Type.RESOLUTION, RESOLUTION_DUE));
	}

	@Test
	void resolutionWinsWhenBothDeadlinesAreMissed() {
		Incident i = incident(); // response is long overdue, and so is the resolution below
		assertThat(SlaBreach.classify(i, RESOLUTION_DUE.plusSeconds(60)).orElseThrow().type()).isEqualTo(Type.RESOLUTION);
	}

	@Test
	void anAnsweredIncidentCannotBreachTheResponseDeadline() {
		Incident i = incident();
		i.setFirstResponseAt(NOW.minusSeconds(1200));
		assertThat(SlaBreach.classify(i, NOW)).isEmpty();
		assertThat(SlaBreach.classify(i, RESOLUTION_DUE.plusSeconds(1)).orElseThrow().type()).isEqualTo(Type.RESOLUTION);
	}

	@Test
	void deadlinesAreExclusive() {
		assertThat(SlaBreach.classify(incident(), RESPONSE_DUE)).isEmpty();
		Incident answered = incident();
		answered.setFirstResponseAt(RESPONSE_DUE.minusSeconds(1));
		assertThat(SlaBreach.classify(answered, RESOLUTION_DUE)).isEmpty();
	}

	@Test
	void nothingIsOverdueYet() {
		assertThat(SlaBreach.classify(incident(), RESPONSE_DUE.minusSeconds(1))).isEmpty();
	}

	@Test
	void onHoldAndInProgressStillCount() {
		for (Status s : new Status[] { Status.OPEN, Status.IN_PROGRESS, Status.ON_HOLD }) {
			Incident i = incident();
			i.setStatus(s);
			assertThat(SlaBreach.classify(i, RESOLUTION_DUE.plusSeconds(1))).as(s.name()).isPresent();
		}
	}

	@Test
	void finishedIncidentsAndAlreadyFlaggedOnesAreIgnored() {
		for (Status s : new Status[] { Status.RESOLVED, Status.CLOSED }) {
			Incident i = incident();
			i.setStatus(s);
			assertThat(SlaBreach.classify(i, RESOLUTION_DUE.plusSeconds(1))).as(s.name()).isEmpty();
		}
		Incident flagged = incident();
		flagged.markSlaBreached(NOW);
		assertThat(SlaBreach.classify(flagged, RESOLUTION_DUE.plusSeconds(1))).isEmpty();
	}
}
