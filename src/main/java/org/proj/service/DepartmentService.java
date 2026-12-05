package org.proj.service;

import org.proj.dto.DepartmentRequest;
import org.proj.dto.DepartmentResponse;
import org.proj.entity.DepartmentEntity;
import org.proj.dto.DepartmentAnalyticsResponse;
import org.proj.dto.DoctorResponse;

import java.util.UUID;
import java.util.List;
import org.proj.dto.PageResponse;

public interface DepartmentService {

    DepartmentResponse createDepartment(DepartmentRequest request);

    DepartmentResponse getDepartmentById(UUID id);

    List<DepartmentResponse> getDepartmentsByHospital(UUID hospitalId);

    PageResponse<DepartmentResponse> getAllDepartments(UUID hospitalId, String search, int page, int size);

    PageResponse<DepartmentResponse> getAllDepartments(String search, int page, int size);

    PageResponse<org.proj.dto.PublicDepartmentResponse> getPublicDepartments(
            UUID hospitalId,
            String search,
            int page,
            int size);

    DepartmentResponse updateDepartment(UUID id, DepartmentRequest request);

    void deleteDepartment(UUID id);

    DepartmentEntity findDepartmentById(UUID departmentId);

    DepartmentEntity findDepartmentByIdAndHospitalId(UUID departmentId, UUID hospitalId);

    PageResponse<DoctorResponse> getDoctorsByDepartment(
            UUID departmentId,
            int page,
            int size);

    DepartmentAnalyticsResponse getDepartmentAnalytics(
            UUID departmentId);

    java.util.Optional<DepartmentEntity> findFirstDepartment();
}
