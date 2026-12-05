package com.ims.comment;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.ims.auth.CurrentUser;
import com.ims.comment.CommentDtos.CommentDto;
import com.ims.comment.CommentDtos.CreateCommentRequest;

@RestController
@RequestMapping("/api/incidents/{incidentId}/comments")
public class CommentController {

	private final CommentService service;

	public CommentController(CommentService service) {
		this.service = service;
	}

	@GetMapping
	public List<CommentDto> list(@PathVariable long incidentId, @AuthenticationPrincipal Jwt jwt) {
		return service.list(incidentId, CurrentUser.of(jwt));
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public CommentDto create(@PathVariable long incidentId, @Valid @RequestBody CreateCommentRequest request,
			@AuthenticationPrincipal Jwt jwt) {
		return service.create(incidentId, request, CurrentUser.of(jwt));
	}
}
