package com.ims.common.error;

import org.springframework.http.HttpStatus;

public class ConflictException extends ApiException {

	public ConflictException(String code, String message) {
		super(HttpStatus.CONFLICT, code, message);
	}

	public static ConflictException staleVersion() {
		return new ConflictException("STALE_VERSION", "Incident was modified by someone else. Reload and retry.");
	}
}
