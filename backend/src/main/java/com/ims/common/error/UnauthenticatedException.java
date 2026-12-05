package com.ims.common.error;

import org.springframework.http.HttpStatus;

public class UnauthenticatedException extends ApiException {

	public UnauthenticatedException(String message) {
		super(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", message);
	}
}
