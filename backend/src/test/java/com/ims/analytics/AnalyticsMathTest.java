package com.ims.analytics;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.ims.incident.Priority;
import com.ims.incident.Status;

class AnalyticsMathTest {

	@Test
	void percentIsRoundedToOneDecimal() {
		assertThat(AnalyticsMath.percent(1, 3)).isEqualTo(33.3);
		assertThat(AnalyticsMath.percent(2, 3)).isEqualTo(66.7);
		assertThat(AnalyticsMath.percent(5, 5)).isEqualTo(100.0);
		assertThat(AnalyticsMath.percent(0, 4)).isEqualTo(0.0);
	}

	@Test
	void percentOfNothingIsNullNotZero() {
		assertThat(AnalyticsMath.percent(0, 0)).isNull();
	}

	@Test
	void secondsBecomeMinutesRoundedToOneDecimal() {
		assertThat(AnalyticsMath.secondsToMinutes(90.0)).isEqualTo(1.5);
		assertThat(AnalyticsMath.secondsToMinutes(100.0)).isEqualTo(1.7);
		assertThat(AnalyticsMath.secondsToMinutes(0.0)).isEqualTo(0.0);
		assertThat(AnalyticsMath.secondsToMinutes(null)).isNull();
	}

	@Test
	void zeroFilledHasEveryConstantInDeclarationOrder() {
		Map<Priority, Long> counts = AnalyticsMath.zeroFilled(Priority.class, Map.of("P2", 7L, "P4", 1L));
		assertThat(counts).containsExactly(Map.entry(Priority.P1, 0L), Map.entry(Priority.P2, 7L),
				Map.entry(Priority.P3, 0L), Map.entry(Priority.P4, 1L));
	}

	@Test
	void zeroFilledIgnoresUnknownNamesAndFillsEmptyInput() {
		assertThat(AnalyticsMath.zeroFilled(Status.class, Map.of("NOT_A_STATUS", 3L)).values()).containsOnly(0L)
				.hasSize(Status.values().length);
	}
}
