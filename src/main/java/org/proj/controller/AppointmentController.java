package org.proj.controller;

import jakarta.validation.Valid;
import org.proj.dto.AppointmentRequest;
import org.proj.dto.PatientAppointmentRequest;
import org.proj.dto.AppointmentResponse;
import org.proj.service.AppointmentService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/appointments")

public class AppointmentController {

    @Autowired
    private AppointmentService appointmentService;

    @Autowired
    private org.proj.service.SlotHoldService slotHoldService;

    @Autowired
    private org.proj.repository.PatientRepo patientRepo;

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'RECEPTIONIST', 'PATIENT')")
    public ResponseEntity<AppointmentResponse> createAppointment(
            @Valid @RequestBody AppointmentRequest request) {

        AppointmentResponse response = appointmentService.createAppointment(request);

        return new ResponseEntity<>(response, HttpStatus.CREATED);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'DOCTOR', 'RECEPTIONIST', 'PATIENT')")
    public ResponseEntity<AppointmentResponse> getAppointmentById(
            @PathVariable UUID id) {
        return ResponseEntity.ok(appointmentService.getAppointmentById(id));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'RECEPTIONIST')")
    public ResponseEntity<List<AppointmentResponse>> getAllAppointments() {
        return ResponseEntity.ok(appointmentService.getAllAppointments());
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'RECEPTIONIST')")
    public ResponseEntity<AppointmentResponse> updateAppointment(
            @PathVariable UUID id,
            @Valid @RequestBody AppointmentRequest request) {
        return ResponseEntity.ok(appointmentService.updateAppointment(id, request));
    }

    @PutMapping("/patient/{id}")
    @PreAuthorize("hasRole('PATIENT')")
    public ResponseEntity<AppointmentResponse> updateAppointmentAsPatient(
            @PathVariable UUID id,
            @Valid @RequestBody PatientAppointmentRequest request) {
        return ResponseEntity.ok(appointmentService.updateAppointmentAsPatient(id, request));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'RECEPTIONIST', 'PATIENT')")
    public ResponseEntity<String> deleteAppointment(
            @PathVariable UUID id) {
        appointmentService.deleteAppointment(id);
        return ResponseEntity.ok("Appointment cancelled successfully");
    }

    @GetMapping("/today")
    @PreAuthorize("hasAnyRole('ADMIN', 'DOCTOR', 'RECEPTIONIST')")
    public ResponseEntity<List<AppointmentResponse>> getTodayAppointments() {
        return ResponseEntity.ok(appointmentService.getTodayAppointments());
    }

    @GetMapping("/doctor/{doctorId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'DOCTOR', 'RECEPTIONIST')")
    public ResponseEntity<List<AppointmentResponse>> getAppointmentsByDoctor(
            @PathVariable UUID doctorId) {
        return ResponseEntity.ok(appointmentService.getAppointmentsByDoctor(doctorId));
    }

    @GetMapping("/patient/{patientId}")
    @PreAuthorize("hasAnyRole('ADMIN','RECEPTIONIST','PATIENT')")
    public ResponseEntity<List<AppointmentResponse>> getAppointmentsByPatient(
            @PathVariable UUID patientId) {
        return ResponseEntity.ok(appointmentService.getAppointmentsByPatient(patientId));
    }

    @GetMapping("/slots")
    @PreAuthorize("hasAnyRole('ADMIN', 'DOCTOR', 'RECEPTIONIST', 'PATIENT')")
    public ResponseEntity<List<java.time.LocalTime>> getAvailableSlots(
            @RequestParam UUID doctorId,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate date) {
        return ResponseEntity.ok(appointmentService.getAvailableSlots(doctorId, date));
    }

    @PostMapping("/slots/hold")
    @PreAuthorize("hasAnyRole('ADMIN', 'RECEPTIONIST', 'PATIENT')")
    public ResponseEntity<java.util.Map<String, Object>> holdSlot(
            @RequestParam UUID doctorId,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate date,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.TIME) java.time.LocalTime time,
            @RequestParam(required = false) UUID patientId) {
        UUID resolvedPatientId = patientId;
        if (resolvedPatientId == null) {
            org.proj.entity.UserEntity user = org.proj.security.SecurityUtils.getCurrentUser();
            resolvedPatientId = patientRepo.findByAccountId(user.getId())
                    .map(org.proj.entity.PatientEntity::getId)
                    .orElse(user.getId());
        }
        org.proj.entity.SlotHoldEntity hold = slotHoldService.holdSlot(doctorId, date, time, resolvedPatientId);
        return ResponseEntity.ok(java.util.Map.of(
                "holdId", hold.getId(),
                "expiresAt", hold.getExpiresAt().toString(),
                "message", "Slot held for 2 minutes."
        ));
    }

    @DeleteMapping("/slots/hold")
    @PreAuthorize("hasAnyRole('ADMIN', 'RECEPTIONIST', 'PATIENT')")
    public ResponseEntity<Void> releaseSlotHold(
            @RequestParam UUID doctorId,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate date,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.TIME) java.time.LocalTime time,
            @RequestParam(required = false) UUID patientId) {
        UUID resolvedPatientId = patientId;
        if (resolvedPatientId == null) {
            org.proj.entity.UserEntity user = org.proj.security.SecurityUtils.getCurrentUser();
            resolvedPatientId = patientRepo.findByAccountId(user.getId())
                    .map(org.proj.entity.PatientEntity::getId)
                    .orElse(user.getId());
        }
        slotHoldService.releaseHold(doctorId, date, time, resolvedPatientId);
        return ResponseEntity.noContent().build();
    }
}
