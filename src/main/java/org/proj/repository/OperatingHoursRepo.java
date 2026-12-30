package org.proj.repository;

import org.proj.entity.OperatingHoursEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface OperatingHoursRepo extends JpaRepository<OperatingHoursEntity, UUID> {

    List<OperatingHoursEntity> findByDepartmentIdAndDoctorIdAndActiveTrue(UUID departmentId, UUID doctorId);

    List<OperatingHoursEntity> findByDepartmentIdAndDoctorIdIsNullAndActiveTrue(UUID departmentId);
}
