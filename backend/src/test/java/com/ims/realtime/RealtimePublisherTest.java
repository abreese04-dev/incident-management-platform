package com.ims.realtime;

import static com.ims.support.Fixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.ims.common.config.ImsProperties;
import com.ims.incident.event.IncidentDomainEvent;
import com.ims.incident.event.IncidentDomainEvent.Type;
import com.ims.notification.NotificationDto;
import com.ims.notification.NotificationService.Delivery;
import com.ims.notification.NotificationType;
import com.ims.notification.NotificationsCreated;
import com.ims.support.Fixtures;
import com.ims.user.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class RealtimePublisherTest {

	StringRedisTemplate redis = mock(StringRedisTemplate.class);
	JsonMapper json = JsonMapper.builder().build();
	RealtimePublisher publisher = new RealtimePublisher(redis, json,
			new ImsProperties(new ImsProperties.Jwt("x".repeat(32), Duration.ofMinutes(15), false),
					new ImsProperties.Auth(Duration.ofDays(7), false, Duration.ofSeconds(10)), new ImsProperties.Cache(Duration.ofMinutes(10), Map.of()),
					new ImsProperties.Sla(false, Duration.ofSeconds(60)), new ImsProperties.Websocket(List.of()), new ImsProperties.Demo(List.of()), "node-7"));

	private static IncidentDomainEvent event() {
		var incident = Fixtures.incident(42, Fixtures.user(10, Role.REQUESTER), 3);
		return IncidentDomainEvent.of(Type.CREATED, incident, 10L, NOW);
	}

	@Test
	void publishesAnEnvelopeWithTheInstanceIdOnTheDocumentedChannel() throws Exception {
		publisher.onIncidentEvent(event());

		ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
		verify(redis).convertAndSend(eq("ims:events"), body.capture());
		JsonNode envelope = json.readTree(body.getValue());
		assertThat(envelope.get("kind").asString()).isEqualTo("INCIDENT");
		assertThat(envelope.get("origin").asString()).isEqualTo("node-7");
		assertThat(envelope.get("payload").get("key").asString()).isEqualTo("INC-42");
		assertThat(envelope.get("payload").get("type").asString()).isEqualTo("CREATED");
		assertThat(envelope.get("payload").get("occurredAt").asString()).isEqualTo(NOW.toString());
	}

	@Test
	void publishesOneNotificationEnvelopePerRecipient() throws Exception {
		NotificationDto dto = new NotificationDto(5, NotificationType.ASSIGNED, "m", 42L, false, NOW);
		publisher.onNotificationsCreated(new NotificationsCreated(List.of(new Delivery(7, dto), new Delivery(8, dto))));

		ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
		verify(redis, times(2)).convertAndSend(eq("ims:events"), body.capture());
		List<JsonNode> envelopes = body.getAllValues().stream().map(json::readTree).toList();
		assertThat(envelopes).extracting(e -> e.get("kind").asString()).containsOnly("NOTIFICATION");
		assertThat(envelopes).extracting(e -> e.get("targetUserId").asLong()).containsExactly(7L, 8L);
		assertThat(envelopes.get(0).get("payload").get("id").asLong()).isEqualTo(5);
	}

	@Test
	void aRedisFailureIsLoggedAsAWarningAndNeverPropagates(CapturedOutput output) {
		doThrow(new RedisConnectionFailureException("redis is down")).when(redis).convertAndSend(anyString(), anyString());

		assertThatCode(() -> publisher.onIncidentEvent(event())).doesNotThrowAnyException();

		assertThat(output.getOut() + output.getErr()).contains("WARN").contains("Could not publish a INCIDENT event")
				.contains("redis is down");
	}

	@Test
	void aFailureForOneRecipientDoesNotSkipTheOthers() {
		doThrow(new RedisConnectionFailureException("blip")).doReturn(1L).when(redis).convertAndSend(anyString(), anyString());
		NotificationDto dto = new NotificationDto(5, NotificationType.ASSIGNED, "m", 42L, false, NOW);

		assertThatCode(() -> publisher.onNotificationsCreated(
				new NotificationsCreated(List.of(new Delivery(7, dto), new Delivery(8, dto))))).doesNotThrowAnyException();

		verify(redis, times(2)).convertAndSend(eq("ims:events"), anyString());
	}
}
