package com.ims.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import com.ims.common.config.ImsProperties;
import com.ims.user.User;

@Service
public class AccessTokenService {

	public record AccessToken(String value, Duration ttl) {
	}

	private final JwtEncoder encoder;
	private final ImsProperties props;
	private final Clock clock;

	public AccessTokenService(JwtEncoder encoder, ImsProperties props, Clock clock) {
		this.encoder = encoder;
		this.props = props;
		this.clock = clock;
	}

	public AccessToken issue(User user) {
		Instant now = Instant.now(clock);
		Duration ttl = props.jwt().accessTtl();
		JwtClaimsSet claims = JwtClaimsSet.builder()
				.subject(String.valueOf(user.getId()))
				.issuedAt(now)
				.expiresAt(now.plus(ttl))
				.claim("email", user.getEmail())
				.claim("name", user.getFullName())
				.claim(CurrentUser.ROLE_CLAIM, user.getRole().name())
				.build();
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
		return new AccessToken(encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue(), ttl);
	}
}
