package com.ims.common.web;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import com.ims.common.error.BadRequestException;

public final class SortSupport {

	private SortSupport() {
	}

	/**
	 * Validates the requested sort against a whitelist (400 otherwise), applies the default when none was given and
	 * appends the id as a tie-breaker so pagination is stable.
	 */
	public static Pageable validated(Pageable pageable, Set<String> allowed, Sort defaultSort) {
		Sort requested = pageable.getSort();
		List<Sort.Order> orders = new ArrayList<>();
		if (requested.isUnsorted()) {
			defaultSort.forEach(orders::add);
		}
		else {
			for (Sort.Order order : requested) {
				if (!allowed.contains(order.getProperty())) {
					throw new BadRequestException("Cannot sort by '" + order.getProperty() + "'. Allowed: "
							+ String.join(", ", allowed.stream().sorted().toList()));
				}
				orders.add(order);
			}
		}
		boolean hasId = orders.stream().anyMatch(o -> o.getProperty().equals("id"));
		if (!hasId) {
			orders.add(new Sort.Order(orders.get(0).getDirection(), "id"));
		}
		return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), Sort.by(orders));
	}
}
