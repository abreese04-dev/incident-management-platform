package com.ims.notification;

import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.ims.auth.CurrentUser;
import com.ims.common.web.PageResponse;

/** The caller's own notifications only; other users' ids are a 404. */
@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

	public record UnreadCount(long count) {
	}

	private final NotificationService service;

	public NotificationController(NotificationService service) {
		this.service = service;
	}

	@GetMapping
	public PageResponse<NotificationDto> list(@RequestParam(defaultValue = "false") boolean unreadOnly, Pageable pageable,
			@AuthenticationPrincipal Jwt jwt) {
		return PageResponse.of(service.list(CurrentUser.of(jwt).id(), unreadOnly, pageable), dto -> dto);
	}

	@GetMapping("/unread-count")
	public UnreadCount unreadCount(@AuthenticationPrincipal Jwt jwt) {
		return new UnreadCount(service.unreadCount(CurrentUser.of(jwt).id()));
	}

	@PostMapping("/{id}/read")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void markRead(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
		service.markRead(id, CurrentUser.of(jwt).id());
	}

	@PostMapping("/read-all")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void markAllRead(@AuthenticationPrincipal Jwt jwt) {
		service.markAllRead(CurrentUser.of(jwt).id());
	}
}
