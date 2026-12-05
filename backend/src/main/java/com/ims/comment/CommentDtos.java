package com.ims.comment;

import java.time.Instant;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.ims.user.UserRef;

public final class CommentDtos {

	private CommentDtos() {
	}

	public record CommentDto(long id, long incidentId, UserRef author, String body, boolean internal, Instant createdAt) {

		public static CommentDto from(Comment c) {
			return new CommentDto(c.getId(), c.getIncidentId(), UserRef.from(c.getAuthor()), c.getBody(), c.isInternal(),
					c.getCreatedAt());
		}
	}

	public record CreateCommentRequest(@NotBlank @Size(max = 5000) String body, boolean internal) {
	}
}
