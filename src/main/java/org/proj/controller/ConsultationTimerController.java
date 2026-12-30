package org.proj.controller;

import lombok.RequiredArgsConstructor;
import org.proj.entity.ConsultationSessionEntity;
import org.proj.entity.DoctorDutyStatusEntity;
import org.proj.entity.DoctorEntity;
import org.proj.entity.UserEntity;
import org.proj.repository.DoctorRepo;
import org.proj.security.SecurityUtils;
import org.proj.service.ConsultationTimerService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class ConsultationTimerController {

    private final ConsultationTimerService consultationTimerService;
    private final DoctorRepo doctorRepo;

    @PostMapping("/consultations/{appointmentId}/start")
    @PreAuthorize("hasAnyRole('DOCTOR', 'ADMIN')")
    public ResponseEntity<ConsultationSessionEntity> startConsultation(@PathVariable UUID appointmentId) {
        return ResponseEntity.ok(consultationTimerService.startConsultation(appointmentId));
    }

    @PostMapping("/consultations/{appointmentId}/end")
    @PreAuthorize("hasAnyRole('DOCTOR', 'ADMIN')")
    public ResponseEntity<Map<String, Object>> endConsultation(@PathVariable UUID appointmentId) {
        return ResponseEntity.ok(consultationTimerService.endConsultation(appointmentId));
    }

    @PatchMapping("/doctors/duty-status")
    @PreAuthorize("hasRole('DOCTOR')")
    public ResponseEntity<DoctorDutyStatusEntity> updateDutyStatus(
            @RequestParam DoctorDutyStatusEntity.DutyStatus status) {
        UserEntity user = SecurityUtils.getCurrentUser();
        DoctorEntity doctor = doctorRepo.findByAccountId(user.getId())
                .orElseThrow(() -> new jakarta.persistence.EntityNotFoundException("Doctor profile not found"));
        return ResponseEntity.ok(consultationTimerService.updateDutyStatus(doctor.getId(), status));
    }
}
