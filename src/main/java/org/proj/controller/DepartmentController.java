package org.proj.controller;

import jakarta.validation.Valid;
import org.proj.dto.DepartmentRequest;
import org.proj.dto.DepartmentResponse;
import org.proj.service.DepartmentService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.proj.dto.PageResponse;
import org.proj.dto.DepartmentAnalyticsResponse;
import org.proj.dto.DoctorResponse;

import java.util.UUID;

@RestController
@RequestMapping("/api/departments")

public class DepartmentController {

    @Autowired
    private DepartmentService departmentService;

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<DepartmentResponse> createDepartment(
            @Valid @RequestBody DepartmentRequest request) {
        DepartmentResponse response = departmentService.createDepartment(request);
        return new ResponseEntity<>(response, HttpStatus.CREATED);
    }

    @GetMapping("/public")
    public ResponseEntity<PageResponse<org.proj.dto.PublicDepartmentResponse>> getPublicDepartments(
            @RequestParam UUID hospitalId,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size) {
        return ResponseEntity.ok(
                departmentService.getPublicDepartments(hospitalId, search, page, size));
    }

    @GetMapping("/hospital/{hospitalId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'DOCTOR', 'RECEPTIONIST', 'PATIENT')")
    public ResponseEntity<java.util.List<DepartmentResponse>> getDepartmentsByHospital(
            @PathVariable UUID hospitalId) {
        return ResponseEntity.ok(departmentService.getDepartmentsByHospital(hospitalId));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'DOCTOR', 'RECEPTIONIST', 'PATIENT')")
    public ResponseEntity<DepartmentResponse> getDepartmentById(
            @PathVariable UUID id) {
        return ResponseEntity.ok(departmentService.getDepartmentById(id));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'DOCTOR', 'RECEPTIONIST', 'PATIENT')")
    public ResponseEntity<PageResponse<DepartmentResponse>> getAllDepartments(
            @RequestParam(required = false) UUID hospitalId,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ResponseEntity.ok(departmentService.getAllDepartments(hospitalId, search, page, size));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<DepartmentResponse> updateDepartment(
            @PathVariable UUID id,
            @Valid @RequestBody DepartmentRequest request) {
        return ResponseEntity.ok(departmentService.updateDepartment(id, request));
    }

    @GetMapping("/{id}/doctors")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<PageResponse<DoctorResponse>> getDoctorsByDepartment(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {

        return ResponseEntity.ok(
                departmentService.getDoctorsByDepartment(
                        id,
                        page,
                        size));
    }

    @GetMapping("/{id}/analytics")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<DepartmentAnalyticsResponse> getDepartmentAnalytics(
            @PathVariable UUID id) {

        return ResponseEntity.ok(
                departmentService.getDepartmentAnalytics(id));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<String> deleteDepartment(
            @PathVariable UUID id) {
        departmentService.deleteDepartment(id);
        return ResponseEntity.ok("Department deactivated successfully");
    }
}
