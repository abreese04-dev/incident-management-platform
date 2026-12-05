package com.ims.common.validation;

import java.nio.charset.StandardCharsets;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class MaxUtf8BytesValidator implements ConstraintValidator<MaxUtf8Bytes, CharSequence> {

	private int max;

	@Override
	public void initialize(MaxUtf8Bytes annotation) {
		this.max = annotation.value();
	}

	@Override
	public boolean isValid(CharSequence value, ConstraintValidatorContext context) {
		if (value == null) {
			return true;
		}
		// a string of n chars has at most 3n UTF-8 bytes per UTF-16 unit; only encode when it could be too long
		if (value.length() <= max / 3) {
			return true;
		}
		return value.toString().getBytes(StandardCharsets.UTF_8).length <= max;
	}
}
