package com.ims.comment;

import java.util.List;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CommentRepository extends JpaRepository<Comment, Long> {

	@EntityGraph(attributePaths = "author")
	List<Comment> findByIncidentIdOrderByCreatedAtAscIdAsc(long incidentId);

	@EntityGraph(attributePaths = "author")
	List<Comment> findByIncidentIdAndInternalFalseOrderByCreatedAtAscIdAsc(long incidentId);
}
