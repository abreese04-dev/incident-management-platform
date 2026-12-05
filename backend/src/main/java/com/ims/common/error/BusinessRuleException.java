package com.ims.common.error;

import org.springframework.http.HttpStatus;

public class BusinessRuleException extends ApiException {

	public BusinessRuleException(String message) {
		super(HttpStatus.UNPROCESSABLE_CONTENT, "BUSINESS_RULE", message);
	}
}
