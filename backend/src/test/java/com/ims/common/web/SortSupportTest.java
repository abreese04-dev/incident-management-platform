package com.ims.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import com.ims.common.error.BadRequestException;

class SortSupportTest {

	private static final Set<String> ALLOWED = Set.of("createdAt", "priority");
	private static final Sort DEFAULT = Sort.by(Sort.Direction.DESC, "createdAt");

	@Test
	void appliesDefaultSortAndAddsIdAsTieBreaker() {
		Pageable p = SortSupport.validated(PageRequest.of(2, 10), ALLOWED, DEFAULT);
		assertThat(p.getSort()).containsExactly(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
		assertThat(p.getPageNumber()).isEqualTo(2);
		assertThat(p.getPageSize()).isEqualTo(10);
	}

	@Test
	void keepsRequestedWhitelistedSortAndMatchesTieBreakerDirection() {
		Pageable p = SortSupport.validated(PageRequest.of(0, 20, Sort.by("priority").ascending()), ALLOWED, DEFAULT);
		assertThat(p.getSort()).containsExactly(Sort.Order.asc("priority"), Sort.Order.asc("id"));
	}

	@Test
	void rejectsUnknownSortFields() {
		assertThatThrownBy(() -> SortSupport.validated(PageRequest.of(0, 20, Sort.by("passwordHash")), ALLOWED, DEFAULT))
				.isInstanceOf(BadRequestException.class)
				.hasMessageContaining("passwordHash");
	}
}
