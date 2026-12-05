package com.ims.realtime;

import java.security.Principal;
import java.util.Locale;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.stereotype.Component;

/**
 * Authentication and authorization for the STOMP layer, on the client inbound channel.
 *
 * <ul>
 * <li>CONNECT must carry {@code Authorization: Bearer <jwt>}. The token is checked with the same
 * {@link JwtDecoder} as the REST API and the resulting authentication becomes the session principal. Its name is the
 * user id (JWT {@code sub}), which is what {@code convertAndSendToUser(userId, ...)} routes on.</li>
 * <li>SUBSCRIBE: {@code /topic/incidents} for staff, {@code /user/queue/notifications} for any authenticated
 * user, everything else denied.</li>
 * <li>SEND is denied outright. The application prefix {@code /app} has no handlers, and without this check a client
 * could SEND straight to {@code /topic/incidents} and the simple broker would fan its forgery out to every agent.</li>
 * </ul>
 *
 * Throwing from {@code preSend} makes Spring answer with a STOMP ERROR frame and close the WebSocket session; the
 * HTTP layer never sees it, so a rejection cannot turn into a 500.
 *
 * <p>The token is only checked at CONNECT (the same trade-off as the stateless REST tokens, ADR 2): a socket that
 * outlives the 15 minute token keeps working until it reconnects, and the client reconnects with a fresh token.
 */
@Component
public class StompAuthChannelInterceptor implements ChannelInterceptor {

	static final String INCIDENTS_TOPIC = "/topic/incidents";
	static final String USER_NOTIFICATIONS = "/user/queue/notifications";
	private static final Set<String> STAFF_AUTHORITIES = Set.of("ROLE_ADMIN", "ROLE_AGENT");
	private static final String BEARER = "bearer ";

	private static final Logger log = LoggerFactory.getLogger(StompAuthChannelInterceptor.class);

	/** Carries a deliberately generic, client-safe message (it is sent back verbatim in the ERROR frame). */
	static final class StompRejectedException extends MessagingException {

		StompRejectedException(String description) {
			super(description);
		}
	}

	private final JwtDecoder jwtDecoder;
	private final JwtAuthenticationConverter authenticationConverter;

	public StompAuthChannelInterceptor(JwtDecoder jwtDecoder, JwtAuthenticationConverter authenticationConverter) {
		this.jwtDecoder = jwtDecoder;
		this.authenticationConverter = authenticationConverter;
	}

	@Override
	public Message<?> preSend(Message<?> message, MessageChannel channel) {
		StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
		StompCommand command = accessor == null ? null : accessor.getCommand();
		if (command == null) {
			return message; // heartbeats and other non-STOMP-frame messages
		}
		switch (command) {
			case CONNECT, STOMP -> accessor.setUser(authenticate(accessor));
			case SUBSCRIBE -> authorizeSubscribe(accessor);
			case SEND -> throw new StompRejectedException("Clients cannot send messages.");
			default -> {
				// UNSUBSCRIBE, DISCONNECT, ACK... carry no data that needs a decision
			}
		}
		return message;
	}

	private Authentication authenticate(StompHeaderAccessor accessor) {
		String header = accessor.getFirstNativeHeader("Authorization");
		if (header == null || !header.toLowerCase(Locale.ROOT).startsWith(BEARER) || header.length() == BEARER.length()) {
			throw new StompRejectedException("Authorization header with a Bearer token is required.");
		}
		try {
			Jwt jwt = jwtDecoder.decode(header.substring(BEARER.length()).trim());
			return authenticationConverter.convert(jwt);
		}
		catch (JwtException | IllegalArgumentException ex) {
			log.debug("STOMP CONNECT rejected: {}", ex.toString());
			throw new StompRejectedException("Invalid or expired access token.");
		}
	}

	private void authorizeSubscribe(StompHeaderAccessor accessor) {
		Principal user = accessor.getUser();
		if (!(user instanceof Authentication auth) || !auth.isAuthenticated()) {
			throw new StompRejectedException("Not authenticated.");
		}
		String destination = accessor.getDestination();
		boolean allowed = switch (destination == null ? "" : destination) {
			case INCIDENTS_TOPIC -> auth.getAuthorities().stream().anyMatch(a -> STAFF_AUTHORITIES.contains(a.getAuthority()));
			case USER_NOTIFICATIONS -> true;
			default -> false;
		};
		if (!allowed) {
			throw new StompRejectedException("Subscription to " + destination + " is not allowed.");
		}
	}
}
