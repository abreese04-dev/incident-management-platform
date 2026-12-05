package com.ims.support;

import java.lang.reflect.Type;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;

import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A real STOMP-over-WebSocket client for integration tests. Everything that arrives lands in a
 * {@link BlockingQueue}, so tests wait with {@code poll(timeout)} and never sleep.
 */
public final class StompTestClient implements AutoCloseable {

	public static final Duration TIMEOUT = Duration.ofSeconds(5);

	/** Messages of one subscription; readiness probes are filtered out. */
	public static final class Feed {

		public final BlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();
		final CompletableFuture<Void> ready = new CompletableFuture<>();

		/** Waits for the first message that matches (messages of other tests' incidents are skipped). */
		public JsonNode next(Predicate<JsonNode> matching) throws InterruptedException {
			long deadline = System.nanoTime() + TIMEOUT.toNanos();
			while (true) {
				long left = deadline - System.nanoTime();
				JsonNode m = left <= 0 ? null : messages.poll(left, TimeUnit.NANOSECONDS);
				if (m == null) {
					throw new AssertionError("no matching message within " + TIMEOUT);
				}
				if (matching.test(m)) {
					return m;
				}
			}
		}
	}

	/** Text of the {@code message} header of each ERROR frame the server sent. */
	public final BlockingQueue<String> errorFrames = new LinkedBlockingQueue<>();
	/** One entry when the connection is lost or closed. */
	public final BlockingQueue<Throwable> closed = new LinkedBlockingQueue<>();

	private final WebSocketStompClient stomp;
	/** Completes at CONNECTED; completes exceptionally when the handshake fails or the connection closes first. */
	private volatile CompletableFuture<StompSession> session = new CompletableFuture<>();

	private StompTestClient(WebSocketStompClient stomp) {
		this.stomp = stomp;
	}

	/** Starts connecting; {@code authorization} is sent verbatim as the CONNECT header (null = no header). */
	public static StompTestClient connect(int port, String authorization, JsonMapper json) {
		return connect(port, authorization, null, json);
	}

	/** @param origin value of the handshake's {@code Origin} header (null = none, like a non-browser client) */
	public static StompTestClient connect(int port, String authorization, String origin, JsonMapper json) {
		WebSocketStompClient stomp = new WebSocketStompClient(new StandardWebSocketClient());
		stomp.setMessageConverter(new JacksonJsonMessageConverter(json));
		StompTestClient client = new StompTestClient(stomp);
		StompHeaders connectHeaders = new StompHeaders();
		if (authorization != null) {
			connectHeaders.add("Authorization", authorization);
		}
		WebSocketHttpHeaders handshakeHeaders = new WebSocketHttpHeaders();
		if (origin != null) {
			handshakeHeaders.setOrigin(origin);
		}
		client.session = stomp.connectAsync("ws://localhost:" + port + "/ws", handshakeHeaders, connectHeaders,
				client.new Handler());
		return client;
	}

	public static StompTestClient connectWithToken(int port, String token, JsonMapper json) {
		return connect(port, "Bearer " + token, json);
	}

	/** Blocks until CONNECTED; fails the test if the server rejected or dropped the connection instead. */
	public StompSession awaitConnected() throws Exception {
		try {
			return session.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (ExecutionException | TimeoutException ex) {
			throw new AssertionError("STOMP connection was not established (errors: " + errorFrames + ")", ex);
		}
	}

	/**
	 * Subscribes and returns once the broker really delivers to this subscription. SUBSCRIBE is processed
	 * asynchronously on the server and a RECEIPT is not available for it, so {@code probe} (a server-side publish to
	 * the destination carrying {@code {"probe":true}}) is repeated until one arrives.
	 */
	public Feed subscribe(String destination, Runnable probe) throws Exception {
		Feed feed = new Feed();
		awaitConnected().subscribe(destination, new StompFrameHandler() {
			@Override
			public Type getPayloadType(StompHeaders headers) {
				return JsonNode.class;
			}

			@Override
			public void handleFrame(StompHeaders headers, Object payload) {
				JsonNode node = (JsonNode) payload;
				if (node.has("probe")) {
					feed.ready.complete(null);
				}
				else {
					feed.messages.add(node);
				}
			}
		});
		long deadline = System.nanoTime() + TIMEOUT.toNanos();
		while (!feed.ready.isDone()) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("subscription to " + destination + " never became active (errors: " + errorFrames + ")");
			}
			probe.run();
			try {
				feed.ready.get(200, TimeUnit.MILLISECONDS);
			}
			catch (TimeoutException ignored) {
				// publish another probe
			}
		}
		return feed;
	}

	/** Subscribes without waiting for readiness; for subscriptions the server is expected to refuse. */
	public void subscribeUnchecked(String destination) throws Exception {
		awaitConnected().subscribe(destination, new StompFrameHandler() {
			@Override
			public Type getPayloadType(StompHeaders headers) {
				return JsonNode.class;
			}

			@Override
			public void handleFrame(StompHeaders headers, Object payload) {
			}
		});
	}

	public void send(String destination, Object payload) throws Exception {
		awaitConnected().send(destination, payload);
	}

	/** Typed as Object on purpose: a Map argument would match the (payload, headers) overload of the messaging template. */
	public static Object probe() {
		return Map.of("probe", true);
	}

	@Override
	public void close() {
		session.thenAccept(StompSession::disconnect);
		stomp.stop();
	}

	private final class Handler extends StompSessionHandlerAdapter {

		@Override
		public void handleFrame(StompHeaders headers, Object payload) {
			// only ERROR frames reach the session-level handler
			errorFrames.add(String.valueOf(headers.getFirst("message")));
		}

		@Override
		public void handleException(StompSession s, StompCommand command, StompHeaders headers, byte[] payload,
				Throwable exception) {
			closed.add(exception);
		}

		@Override
		public void handleTransportError(StompSession s, Throwable exception) {
			closed.add(exception);
		}
	}
}
