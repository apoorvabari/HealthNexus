package org.proj.service;

import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.proj.entity.*;
import org.proj.repository.*;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;

@Service
@Slf4j
@RequiredArgsConstructor
public class ConsultationTimerService {

    private final ConsultationSessionRepo sessionRepo;
    private final DoctorDutyStatusRepo dutyStatusRepo;
    private final AppointmentRepo appointmentRepo;
    private final SlotGenerationService slotGenerationService;
    private final SimpMessagingTemplate messagingTemplate;

    public record WaitingPatientEstimate(
            UUID appointmentId,
            LocalTime estimatedStartTime,
            boolean pastClosingTime) {}

    public LocalDateTime nowInAppZone() {
        return LocalDateTime.now(slotGenerationService.getAppZoneId());
    }

    public ConsultationSessionEntity.TimerResult classifyDuration(
            Duration duration,
            int earlyThresholdMinutes,
            int overrunThresholdMinutes) {
        long seconds = Math.max(0L, duration.getSeconds());
        if (seconds < earlyThresholdMinutes * 60L) {
            return ConsultationSessionEntity.TimerResult.EARLY;
        }
        if (seconds > overrunThresholdMinutes * 60L) {
            return ConsultationSessionEntity.TimerResult.OVERRUN;
        }
        return ConsultationSessionEntity.TimerResult.ON_TIME;
    }

    public List<WaitingPatientEstimate> recalculateWaitingQueue(
            LocalTime nowTime,
            long remainingCurrentMinutes,
            int expectedDurationMinutes,
            LocalTime closingTime,
            List<UUID> waitingAppointmentIds) {
        List<WaitingPatientEstimate> estimates = new ArrayList<>();
        long offsetMinutes = Math.max(0L, remainingCurrentMinutes);
        for (UUID apptId : waitingAppointmentIds) {
            LocalTime est = nowTime.plusMinutes(offsetMinutes);
            boolean pastClosing = closingTime != null && est.isAfter(closingTime);
            estimates.add(new WaitingPatientEstimate(apptId, est, pastClosing));
            offsetMinutes += expectedDurationMinutes;
        }
        return estimates;
    }

    @Transactional
    public ConsultationSessionEntity startConsultation(UUID appointmentId) {
        AppointmentEntity appt = appointmentRepo.findById(appointmentId)
                .orElseThrow(() -> new EntityNotFoundException("Appointment not found"));
        UUID doctorId = appt.getDoctor().getId();
        LocalDateTime now = nowInAppZone();

        ConsultationSessionEntity session = sessionRepo.findByAppointmentId(appointmentId)
                .orElseGet(() -> ConsultationSessionEntity.builder()
                        .appointmentId(appointmentId)
                        .doctorId(doctorId)
                        .startedAt(now)
                        .build());
        session.setStartedAt(now);
        session.setEndedAt(null);
        session.setDurationMinutes(null);
        session.setResult(null);
        ConsultationSessionEntity saved = sessionRepo.save(session);

        setDutyStatusInternal(doctorId, DoctorDutyStatusEntity.DutyStatus.IN_CONSULTATION, now);
        log.info("[AUDIT] CONSULTATION_START: appointmentId={}, doctorId={}, startedAt={}",
                appointmentId, doctorId, now);

        broadcastQueueEvent(doctorId, Map.of(
                "eventType", "CONSULTATION_STARTED",
                "appointmentId", appointmentId.toString(),
                "doctorId", doctorId.toString(),
                "startedAt", now.toString(),
                "dutyStatus", DoctorDutyStatusEntity.DutyStatus.IN_CONSULTATION.name()
        ));
        return saved;
    }

    @Transactional
    public Map<String, Object> endConsultation(UUID appointmentId) {
        AppointmentEntity appt = appointmentRepo.findById(appointmentId)
                .orElseThrow(() -> new EntityNotFoundException("Appointment not found"));
        UUID doctorId = appt.getDoctor().getId();
        UUID deptId = appt.getDoctor().getDepartment() != null ? appt.getDoctor().getDepartment().getId() : null;
        LocalDateTime now = nowInAppZone();

        ConsultationSessionEntity session = sessionRepo.findByAppointmentId(appointmentId)
                .orElseThrow(() -> new IllegalStateException("Consultation timer has not been started for this appointment"));

        OperatingHoursEntity hours = slotGenerationService.resolveOperatingHours(deptId, doctorId, now.getDayOfWeek());
        int earlyLimit = hours.getEarlyThresholdMinutes() != null ? hours.getEarlyThresholdMinutes() : 10;
        int overrunLimit = hours.getOverrunThresholdMinutes() != null ? hours.getOverrunThresholdMinutes() : 15;
        int expectedDuration = hours.getSlotLengthMinutes() != null ? hours.getSlotLengthMinutes() : 15;

        Duration elapsed = Duration.between(session.getStartedAt(), now);
        long durationMinutes = Math.max(0L, elapsed.toMinutes());
        ConsultationSessionEntity.TimerResult result = classifyDuration(elapsed, earlyLimit, overrunLimit);

        session.setEndedAt(now);
        session.setDurationMinutes(durationMinutes);
        session.setResult(result);
        sessionRepo.save(session);

        setDutyStatusInternal(doctorId, DoctorDutyStatusEntity.DutyStatus.ONLINE, now);

        long deltaMinutes = 0L;
        if (result == ConsultationSessionEntity.TimerResult.OVERRUN) {
            deltaMinutes = Math.max(1L, durationMinutes - overrunLimit);
        } else if (result == ConsultationSessionEntity.TimerResult.EARLY) {
            deltaMinutes = Math.max(1L, earlyLimit - durationMinutes);
        }

        List<AppointmentEntity> waiting = appointmentRepo
                .findByDoctorIdAndAppointmentDateAndHospitalId(doctorId, now.toLocalDate(), appt.getHospital().getId())
                .stream()
                .filter(a -> a.getAppointmentStatus() == AppointmentEntity.AppointmentStatus.SCHEDULED
                        || a.getAppointmentStatus() == AppointmentEntity.AppointmentStatus.CHECKED_IN)
                .sorted(Comparator.comparing(AppointmentEntity::getAppointmentTime))
                .toList();

        LocalTime closingTime = (hours.getMode() == OperatingHoursEntity.OperatingMode.SET_HOURS)
                ? hours.getEndTime()
                : null;
        List<WaitingPatientEstimate> shifted = (result == ConsultationSessionEntity.TimerResult.OVERRUN)
                ? recalculateWaitingQueue(
                        now.toLocalTime(),
                        0L,
                        expectedDuration,
                        closingTime,
                        waiting.stream().map(AppointmentEntity::getId).toList())
                : List.of();

        log.info("[AUDIT] CONSULTATION_END: appointmentId={}, doctorId={}, durationMinutes={}, result={}, waitingCount={}",
                appointmentId, doctorId, durationMinutes, result, waiting.size());

        Map<String, Object> payload = new HashMap<>();
        payload.put("eventType", "CONSULTATION_ENDED");
        payload.put("appointmentId", appointmentId.toString());
        payload.put("doctorId", doctorId.toString());
        payload.put("durationMinutes", durationMinutes);
        payload.put("result", result.name());
        payload.put("deltaMinutes", deltaMinutes);
        payload.put("suggestCallNext", result == ConsultationSessionEntity.TimerResult.EARLY && !waiting.isEmpty());
        payload.put("waitingCount", waiting.size());
        payload.put("shiftedEstimates", shifted);
        payload.put("dutyStatus", DoctorDutyStatusEntity.DutyStatus.ONLINE.name());
        broadcastQueueEvent(doctorId, payload);

        return payload;
    }

    @Transactional
    public DoctorDutyStatusEntity updateDutyStatus(UUID doctorId, DoctorDutyStatusEntity.DutyStatus status) {
        if (status == DoctorDutyStatusEntity.DutyStatus.IN_CONSULTATION) {
            throw new IllegalArgumentException("IN_CONSULTATION status is managed automatically by consultation start/end.");
        }
        LocalDateTime now = nowInAppZone();
        DoctorDutyStatusEntity saved = setDutyStatusInternal(doctorId, status, now);
        log.info("[AUDIT] DOCTOR_DUTY_STATUS: doctorId={}, status={}", doctorId, status);
        broadcastQueueEvent(doctorId, Map.of(
                "eventType", "DUTY_STATUS_CHANGED",
                "doctorId", doctorId.toString(),
                "dutyStatus", status.name(),
                "updatedAt", now.toString()
        ));
        return saved;
    }

    private DoctorDutyStatusEntity setDutyStatusInternal(
            UUID doctorId,
            DoctorDutyStatusEntity.DutyStatus status,
            LocalDateTime now) {
        DoctorDutyStatusEntity entity = dutyStatusRepo.findById(doctorId)
                .orElseGet(() -> DoctorDutyStatusEntity.builder().doctorId(doctorId).build());
        entity.setStatus(status);
        entity.setUpdatedAt(now);
        return dutyStatusRepo.save(entity);
    }

    private void broadcastQueueEvent(UUID doctorId, Map<String, Object> payload) {
        messagingTemplate.convertAndSend("/topic/doctor/" + doctorId + "/queue", payload);
    }
}
