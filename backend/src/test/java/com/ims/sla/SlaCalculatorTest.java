package com.ims.sla;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.ims.incident.Status;
import com.ims.support.Fixtures;

class SlaCalculatorTest {

	// A 400 minute window that started 100 minutes ago: 25% of the window is 100 minutes.
	private static final Instant NOW = Fixtures.NOW;
	private static final Instant CREATED = NOW.minus(Duration.ofMinutes(300));
	private static final Instant DUE = CREATED.plus(Duration.ofMinutes(400));

	private final SlaCalculator calc = new SlaCalculator(Fixtures.clockAt(NOW));

	private SlaCalculator at(Instant now) {
		return new SlaCalculator(Fixtures.clockAt(now));
	}

	@Test
	void dueDateIsCreatedAtPlusPolicyMinutes() {
		assertThat(calc.dueAt(CREATED, 240)).isEqualTo(CREATED.plus(Duration.ofHours(4)));
	}

	@Test
	void onTrackWhenMoreThanAQuarterOfTheWindowRemains() {
		// remaining 101 minutes of 400 (25.25%)
		Instant now = DUE.minus(Duration.ofMinutes(101));
		assertThat(at(now).stateOf(Status.IN_PROGRESS, false, CREATED, DUE, null, null)).isEqualTo(SlaState.ON_TRACK);
	}

	@Test
	void exactlyTwentyFivePercentRemainingIsStillOnTrack() {
		// the contract says "less than 25%" is at risk, so the boundary itself is not
		Instant now = DUE.minus(Duration.ofMinutes(100));
		assertThat(at(now).stateOf(Status.OPEN, false, CREATED, DUE, null, null)).isEqualTo(SlaState.ON_TRACK);
	}

	@Test
	void justUnderTwentyFivePercentRemainingIsAtRisk() {
		Instant now = DUE.minus(Duration.ofMinutes(100)).plusSeconds(1);
		assertThat(at(now).stateOf(Status.OPEN, false, CREATED, DUE, null, null)).isEqualTo(SlaState.AT_RISK);
	}

	@Test
	void atTheDueInstantItIsAtRiskNotYetBreached() {
		assertThat(at(DUE).stateOf(Status.ON_HOLD, false, CREATED, DUE, null, null)).isEqualTo(SlaState.AT_RISK);
	}

	@Test
	void breachedOnceNowIsAfterTheDueDate() {
		assertThat(at(DUE.plusSeconds(1)).stateOf(Status.IN_PROGRESS, false, CREATED, DUE, null, null))
				.isEqualTo(SlaState.BREACHED);
	}

	@Test
	void breachedFlagWinsEvenBeforeTheDueDate() {
		assertThat(calc.stateOf(Status.OPEN, true, CREATED, DUE, null, null)).isEqualTo(SlaState.BREACHED);
	}

	@Test
	void resolvedInTimeIsMet() {
		assertThat(calc.stateOf(Status.RESOLVED, false, CREATED, DUE, DUE.minusSeconds(60), null)).isEqualTo(SlaState.MET);
	}

	@Test
	void resolvedExactlyAtTheDueInstantIsMet() {
		assertThat(calc.stateOf(Status.CLOSED, false, CREATED, DUE, DUE, DUE.plusSeconds(10))).isEqualTo(SlaState.MET);
	}

	@Test
	void resolvedLateIsBreachedEvenIfTheFlagWasNeverSet() {
		assertThat(calc.stateOf(Status.RESOLVED, false, CREATED, DUE, DUE.plusSeconds(1), null)).isEqualTo(SlaState.BREACHED);
	}

	@Test
	void resolvedInTimeButFlaggedIsBreached() {
		assertThat(calc.stateOf(Status.CLOSED, true, CREATED, DUE, DUE.minusSeconds(60), DUE)).isEqualTo(SlaState.BREACHED);
	}

	@Test
	void finishedIncidentsIgnoreTheClock() {
		SlaCalculator muchLater = at(DUE.plus(Duration.ofDays(30)));
		assertThat(muchLater.stateOf(Status.CLOSED, false, CREATED, DUE, DUE.minusSeconds(5), DUE)).isEqualTo(SlaState.MET);
	}

	@Test
	void cancelledIncidentUsesClosedAtAsCompletionTime() {
		assertThat(calc.stateOf(Status.CLOSED, false, CREATED, DUE, null, CREATED.plusSeconds(600))).isEqualTo(SlaState.MET);
		assertThat(calc.stateOf(Status.CLOSED, false, CREATED, DUE, null, DUE.plusSeconds(600))).isEqualTo(SlaState.BREACHED);
	}
}
