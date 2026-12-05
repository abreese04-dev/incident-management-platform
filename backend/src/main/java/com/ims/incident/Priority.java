package com.ims.incident;

/** P1 is the most critical; declaration order is severity order. */
public enum Priority {
	P1, P2, P3, P4;

	/** One level more urgent; P1 stays P1. */
	public Priority escalated() {
		return this == P1 ? P1 : values()[ordinal() - 1];
	}
}
