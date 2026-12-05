package com.ims.sla;

import org.springframework.data.jpa.repository.JpaRepository;

import com.ims.incident.Priority;

public interface SlaPolicyRepository extends JpaRepository<SlaPolicy, Priority> {
}
