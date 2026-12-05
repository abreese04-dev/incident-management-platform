package com.ims.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SearchPatternsTest {

	@Test
	void wrapsInputInContainsWildcardsAndLowerCasesIt() {
		assertThat(SearchPatterns.contains("VPN Down")).isEqualTo("%vpn down%");
	}

	@Test
	void trimsSurroundingWhitespace() {
		assertThat(SearchPatterns.contains("  vpn  ")).isEqualTo("%vpn%");
	}

	@ParameterizedTest(name = "[{0}] -> [{1}]")
	@CsvSource(delimiter = '|', quoteCharacter = '"', value = {
			"100%|%100\\%%",
			"a_b|%a\\_b%",
			"C:\\temp|%c:\\\\temp%",
			"%_\\|%\\%\\_\\\\%"
	})
	void escapesLikeMetacharacters(String input, String expected) {
		assertThat(SearchPatterns.contains(input)).isEqualTo(expected);
	}

	@Test
	void userInputNeverContainsAnUnescapedWildcard() {
		String pattern = SearchPatterns.contains("%%__\\");
		String inner = pattern.substring(1, pattern.length() - 1);
		// every % or _ inside is preceded by an escape character
		for (int i = 0; i < inner.length(); i++) {
			char c = inner.charAt(i);
			if (c == '\\') {
				i++; // skip the escaped char
			}
			else {
				assertThat(c).isNotIn('%', '_');
			}
		}
	}

	@Test
	void unicodeIsLowerCasedWithoutLocaleSurprises() {
		// Turkish locale would turn I into a dotless i; Locale.ROOT must be used
		assertThat(SearchPatterns.contains("INCIDENT")).isEqualTo("%incident%");
	}
}
