package org.proj.repository;

import org.proj.entity.DoctorDutyStatusEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface DoctorDutyStatusRepo extends JpaRepository<DoctorDutyStatusEntity, UUID> {
}
