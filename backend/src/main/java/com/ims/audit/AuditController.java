package com.ims.audit;

import java.time.Instant;

import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ims.common.web.PageResponse;

@RestController
@RequestMapping("/api/audit")
public class AuditController {

	private final AuditQueryService service;

	public AuditController(AuditQueryService service) {
		this.service = service;
	}

	@GetMapping
	@PreAuthorize("hasRole('ADMIN')")
	public PageResponse<AuditEventDto> search(
			@RequestParam(required = false) AuditEntityType entityType,
			@RequestParam(required = false) Long entityId,
			@RequestParam(required = false) Long actorId,
			@RequestParam(required = false) AuditAction action,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
			Pageable pageable) {
		var page = service.search(new AuditQueryService.Filter(entityType, entityId, actorId, action, from, to), pageable);
		return PageResponse.of(page, dto -> dto);
	}
}
