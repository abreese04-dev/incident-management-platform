package com.ims.realtime;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

@Configuration(proxyBeanMethods = false)
public class RedisRelayConfig {

	@Bean
	public RedisMessageListenerContainer realtimeListenerContainer(RedisConnectionFactory connectionFactory,
			RealtimeRelay relay) {
		RedisMessageListenerContainer container = new RedisMessageListenerContainer();
		container.setConnectionFactory(connectionFactory);
		container.addMessageListener(relay, new ChannelTopic(RealtimeEnvelope.CHANNEL));
		return container;
	}
}
