package org.proj.controller;

import org.proj.dto.*;
import org.proj.service.AdminService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminController {

    @Autowired
    private AdminService adminService;

    @Autowired
    private org.proj.service.DoctorService doctorService;

    @Autowired
    private org.proj.service.ReceptionistService receptionistService;

    private UUID getCurrentAdminId() {
        org.proj.entity.UserEntity user = org.proj.security.SecurityUtils.getCurrentUser();
        if (user == null) {
            throw new RuntimeException("Unauthorized");
        }
        return user.getId();
    }

    @PutMapping("/doctors/{id}/verification")
    public ResponseEntity<DoctorResponse> updateDoctorVerification(
            @PathVariable UUID id,
            @Valid @RequestBody DoctorVerificationRequest request) {

        return ResponseEntity.ok(
                adminService.updateDoctorVerification(
                        id,
                        request,
                        getCurrentAdminId()));
    }

    @PutMapping("/doctors/{id}/assign-departments")
    public ResponseEntity<DoctorResponse> assignDoctorDepartments(
            @PathVariable UUID id,
            @Valid @RequestBody AssignDoctorDepartmentsRequest request) {

        return ResponseEntity.ok(
                doctorService.assignDoctorDepartments(id, request));
    }

    @DeleteMapping("/doctors/{id}/hospitals/{hospitalId}")
    public ResponseEntity<DoctorResponse> unassignDoctorFromHospital(
            @PathVariable UUID id,
            @PathVariable UUID hospitalId) {

        return ResponseEntity.ok(
                doctorService.unassignDoctorFromHospital(id, hospitalId));
    }

    @PutMapping("/doctors/{id}/status")
    public ResponseEntity<DoctorResponse> updateDoctorStatus(
            @PathVariable UUID id,
            @Valid @RequestBody StatusUpdateRequest request) {

        return ResponseEntity.ok(
                adminService.updateDoctorStatus(
                        id,
                        request,
                        getCurrentAdminId()));
    }

    @PutMapping("/doctors/{id}/block")
    public ResponseEntity<DoctorResponse> toggleDoctorBlock(
            @PathVariable UUID id,
            @RequestParam boolean block) {

        return ResponseEntity.ok(
                adminService.toggleDoctorBlock(
                        id,
                        block,
                        getCurrentAdminId()));
    }

    @PostMapping("/hospitals/{id}/link")
    public ResponseEntity<HospitalResponse> linkHospitalToAdmin(
            @PathVariable UUID id) {

        return ResponseEntity.ok(
                adminService.linkHospitalToAdmin(
                        id,
                        getCurrentAdminId()));
    }

    @PutMapping("/hospitals/{id}/status")
    public ResponseEntity<HospitalResponse> updateHospitalStatus(
            @PathVariable UUID id,
            @Valid @RequestBody StatusUpdateRequest request) {

        return ResponseEntity.ok(
                adminService.updateHospitalStatus(
                        id,
                        request,
                        getCurrentAdminId()));
    }

    @PutMapping("/hospitals/{id}/verification")
    public ResponseEntity<HospitalResponse> updateHospitalVerification(
            @PathVariable UUID id,
            @Valid @RequestBody HospitalVerificationRequest request) {

        return ResponseEntity.ok(
                adminService.updateHospitalVerification(
                        id,
                        request,
                        getCurrentAdminId()));
    }

    @PutMapping("/receptionists/{id}")
    public ResponseEntity<ReceptionistResponse> updateReceptionist(
            @PathVariable UUID id,
            @Valid @RequestBody ReceptionistRequest request) {

        return ResponseEntity.ok(
                receptionistService.updateReceptionist(id, request));
    }

    @PutMapping("/users/{id}/block")
    public ResponseEntity<RegisterResponse> toggleUserBlock(
            @PathVariable UUID id,
            @RequestParam boolean block) {

        return ResponseEntity.ok(
                adminService.toggleUserBlock(
                        id,
                        block,
                        getCurrentAdminId()));
    }

    @GetMapping("/analytics")
    public ResponseEntity<AnalyticsResponse> getPlatformAnalytics() {

        return ResponseEntity.ok(
                adminService.getPlatformAnalytics());
    }

    @GetMapping("/dashboard/stats")
    public ResponseEntity<AdminDashboardStatsResponse> getDashboardStats() {

        return ResponseEntity.ok(
                adminService.getDashboardStats());
    }

    @GetMapping("/settings")
    public ResponseEntity<List<SystemSettingsResponse>> getAllSystemSettings() {

        return ResponseEntity.ok(
                adminService.getAllSystemSettings());
    }

    @PutMapping("/settings")
    public ResponseEntity<SystemSettingsResponse> updateSystemSetting(
            @Valid @RequestBody SystemSettingsRequest request) {

        return ResponseEntity.ok(
                adminService.updateSystemSetting(
                        request,
                        getCurrentAdminId()));
    }

    @GetMapping("/audit-logs")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<PageResponse<AuditLogResponse>> getAuditLogs(
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {

        return ResponseEntity.ok(
                adminService.getAuditLogs(
                        search,
                        page,
                        size));
    }
}
