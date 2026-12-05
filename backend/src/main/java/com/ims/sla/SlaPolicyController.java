package com.ims.sla;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ims.auth.CurrentUser;
import com.ims.incident.Priority;

@RestController
@RequestMapping("/api/sla-policies")
public class SlaPolicyController {

	private final SlaPolicyService service;

	public SlaPolicyController(SlaPolicyService service) {
		this.service = service;
	}

	@GetMapping
	@PreAuthorize("hasAnyRole('ADMIN','AGENT')")
	public List<SlaPolicyDto> list() {
		return service.findAll();
	}

	@PutMapping("/{priority}")
	@PreAuthorize("hasRole('ADMIN')")
	public SlaPolicyDto update(@PathVariable Priority priority, @Valid @RequestBody UpdateSlaPolicyRequest request,
			@AuthenticationPrincipal Jwt jwt) {
		return service.update(priority, request, CurrentUser.of(jwt));
	}
}
