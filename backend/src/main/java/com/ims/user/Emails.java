package com.ims.user;

import java.util.Locale;

public final class Emails {

	private Emails() {
	}

	/** Emails are stored trimmed and lower-cased; request records apply this in their constructors, before validation runs. */
	public static String normalize(String email) {
		return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
	}
}
