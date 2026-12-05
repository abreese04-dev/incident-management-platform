package com.ims.incident;

import static com.ims.incident.Status.CLOSED;
import static com.ims.incident.Status.IN_PROGRESS;
import static com.ims.incident.Status.ON_HOLD;
import static com.ims.incident.Status.OPEN;
import static com.ims.incident.Status.RESOLVED;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class StatusTransitionsTest {

	private static final Map<Status, Set<Status>> EXPECTED = Map.of(
			OPEN, EnumSet.of(IN_PROGRESS, CLOSED),
			IN_PROGRESS, EnumSet.of(ON_HOLD, RESOLVED),
			ON_HOLD, EnumSet.of(IN_PROGRESS),
			RESOLVED, EnumSet.of(CLOSED, IN_PROGRESS),
			CLOSED, EnumSet.noneOf(Status.class));

	/** Every one of the 25 (from, to) pairs, so adding a status forces a conscious decision here. */
	static Stream<Arguments> fullMatrix() {
		return EnumSet.allOf(Status.class).stream()
				.flatMap(from -> EnumSet.allOf(Status.class).stream()
						.map(to -> Arguments.of(from, to, EXPECTED.get(from).contains(to))));
	}

	@ParameterizedTest(name = "{0} -> {1} allowed={2}")
	@MethodSource("fullMatrix")
	void transitionTableMatchesContract(Status from, Status to, boolean allowed) {
		assertThat(StatusTransitions.isAllowed(from, to)).isEqualTo(allowed);
	}

	@Test
	void closedIsTerminal() {
		assertThat(StatusTransitions.targetsFrom(CLOSED)).isEmpty();
	}

	@Test
	void selfTransitionsAreNeverAllowed() {
		for (Status s : Status.values()) {
			assertThat(StatusTransitions.isAllowed(s, s)).as(s.name()).isFalse();
		}
	}

	@ParameterizedTest(name = "{0} -> {1} reporter move={2}")
	@MethodSource("fullMatrix")
	void reporterMayOnlyConfirmOrReopenAResolvedIncident(Status from, Status to, boolean ignored) {
		boolean expected = from == RESOLVED && (to == CLOSED || to == IN_PROGRESS);
		assertThat(StatusTransitions.isReporterMove(from, to)).isEqualTo(expected);
	}

	@Test
	void everyReporterMoveIsAlsoAValidTransition() {
		for (Status from : Status.values()) {
			for (Status to : Status.values()) {
				if (StatusTransitions.isReporterMove(from, to)) {
					assertThat(StatusTransitions.isAllowed(from, to)).isTrue();
				}
			}
		}
	}
}
