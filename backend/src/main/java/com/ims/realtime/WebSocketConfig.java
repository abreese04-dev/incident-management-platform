package com.ims.realtime;

import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.converter.MessageConverter;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import com.ims.common.config.ImsProperties;

import tools.jackson.databind.json.JsonMapper;

/**
 * STOMP over a native WebSocket at {@code /ws} (no SockJS) with the in-memory simple broker; cross-instance fan-out is
 * done by Redis pub/sub ({@link RealtimePublisher} / {@link RealtimeRelay}), not by a full external broker.
 *
 * <p><b>Origins and CSWSH.</b> Cross-site WebSocket hijacking works because browsers attach cookies to a cross-site
 * handshake, so a hostile page can ride a victim's cookie session. Nothing here is authenticated by cookie: the
 * handshake itself grants nothing, and the identity is established by the {@code Authorization: Bearer} header of the
 * STOMP CONNECT frame, which a browser never adds by itself and which the SPA keeps in memory only (ADR 3). A
 * foreign page can neither read that token nor make the browser send it. On top of that, the handshake is
 * same-origin only unless an origin is listed in {@code ims.websocket.allowed-origin-patterns}.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

	/** Server heartbeats (ms) keep idle proxies (nginx proxy_read_timeout) from cutting quiet sockets. */
	private static final long[] HEARTBEAT = { 10_000, 10_000 };

	private final ImsProperties props;
	private final StompAuthChannelInterceptor authInterceptor;
	private final JsonMapper json;
	private final TaskScheduler brokerScheduler;

	public WebSocketConfig(ImsProperties props, StompAuthChannelInterceptor authInterceptor, JsonMapper json,
			@Lazy @Qualifier("messageBrokerTaskScheduler") TaskScheduler brokerScheduler) {
		this.props = props;
		this.authInterceptor = authInterceptor;
		this.json = json;
		this.brokerScheduler = brokerScheduler;
	}

	@Override
	public void registerStompEndpoints(StompEndpointRegistry registry) {
		List<String> patterns = props.websocket().allowedOriginPatterns();
		var endpoint = registry.addEndpoint("/ws");
		if (patterns != null && !patterns.isEmpty()) {
			endpoint.setAllowedOriginPatterns(patterns.toArray(String[]::new)); // without this call: same-origin only
		}
	}

	@Override
	public void configureMessageBroker(MessageBrokerRegistry registry) {
		registry.enableSimpleBroker("/topic", "/queue")
				.setHeartbeatValue(HEARTBEAT)
				.setTaskScheduler(brokerScheduler);
		registry.setApplicationDestinationPrefixes("/app"); // reserved; clients may not SEND (see the interceptor)
		registry.setUserDestinationPrefix("/user");
	}

	@Override
	public void configureClientInboundChannel(ChannelRegistration registration) {
		registration.interceptors(authInterceptor);
	}

	@Override
	public boolean configureMessageConverters(List<MessageConverter> converters) {
		// the same JsonMapper as the REST API, so Instants are ISO-8601 strings on the socket as well
		converters.add(new JacksonJsonMessageConverter(json));
		return false;
	}
}
