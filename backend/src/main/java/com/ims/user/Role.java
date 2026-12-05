package com.ims.user;

public enum Role {
	ADMIN, AGENT, REQUESTER;

	public boolean isStaff() {
		return this == ADMIN || this == AGENT;
	}
}
