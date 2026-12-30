package org.proj.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.proj.entity.SlotHoldEntity;
import org.proj.exception.SlotConflictException;
import org.proj.repository.SlotHoldRepo;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;

@Service
@Slf4j
@RequiredArgsConstructor
public class SlotHoldService {

    public static final int HOLD_MINUTES = 2;

    private final SlotHoldRepo slotHoldRepo;
    private final SlotGenerationService slotGenerationService;
    private final SimpMessagingTemplate messagingTemplate;

    public LocalDateTime nowInAppZone() {
        return LocalDateTime.now(slotGenerationService.getAppZoneId());
    }

    @Transactional
    public SlotHoldEntity holdSlot(UUID doctorId, LocalDate slotDate, LocalTime slotTime, UUID patientId) {
        LocalDateTime now = nowInAppZone();
        // Clean up any expired hold on this exact slot first
        Optional<SlotHoldEntity> existingOpt = slotHoldRepo.findByDoctorIdAndSlotDateAndSlotTime(doctorId, slotDate, slotTime);
        if (existingOpt.isPresent()) {
            SlotHoldEntity existing = existingOpt.get();
            if (existing.getExpiresAt().isAfter(now) && !existing.getPatientId().equals(patientId)) {
                throw new SlotConflictException("This slot is currently held by another patient. Please choose another time.");
            }
            existing.setPatientId(patientId);
            existing.setExpiresAt(now.plusMinutes(HOLD_MINUTES));
            SlotHoldEntity saved = slotHoldRepo.saveAndFlush(existing);
            log.info("[AUDIT] SLOT_HOLD refreshed: doctorId={}, date={}, time={}, patientId={}, expiresAt={}",
                    doctorId, slotDate, slotTime, patientId, saved.getExpiresAt());
            broadcastSlotEvent(doctorId, slotDate, slotTime, "HELD", patientId);
            return saved;
        }

        try {
            SlotHoldEntity hold = SlotHoldEntity.builder()
                    .doctorId(doctorId)
                    .slotDate(slotDate)
                    .slotTime(slotTime)
                    .patientId(patientId)
                    .expiresAt(now.plusMinutes(HOLD_MINUTES))
                    .build();
            SlotHoldEntity saved = slotHoldRepo.saveAndFlush(hold);
            log.info("[AUDIT] SLOT_HOLD created: doctorId={}, date={}, time={}, patientId={}, expiresAt={}",
                    doctorId, slotDate, slotTime, patientId, saved.getExpiresAt());
            broadcastSlotEvent(doctorId, slotDate, slotTime, "HELD", patientId);
            return saved;
        } catch (DataIntegrityViolationException e) {
            throw new SlotConflictException("This slot was just held by another patient. Please choose another time.");
        }
    }

    @Transactional
    public void releaseHold(UUID doctorId, LocalDate slotDate, LocalTime slotTime, UUID patientId) {
        int deleted = slotHoldRepo.deleteByDoctorAndSlotAndPatient(doctorId, slotDate, slotTime, patientId);
        if (deleted > 0) {
            log.info("[AUDIT] SLOT_RELEASE: doctorId={}, date={}, time={}, patientId={}",
                    doctorId, slotDate, slotTime, patientId);
            broadcastSlotEvent(doctorId, slotDate, slotTime, "RELEASED", patientId);
        }
    }

    @Transactional(readOnly = true)
    public Set<LocalTime> getActiveHeldTimes(UUID doctorId, LocalDate slotDate) {
        LocalDateTime now = nowInAppZone();
        List<SlotHoldEntity> active = slotHoldRepo.findByDoctorIdAndSlotDateAndExpiresAtAfter(doctorId, slotDate, now);
        Set<LocalTime> times = new HashSet<>();
        for (SlotHoldEntity h : active) {
            times.add(h.getSlotTime());
        }
        return times;
    }

    @Scheduled(fixedRate = 30000)
    @Transactional
    public void cleanupExpiredHolds() {
        int removed = slotHoldRepo.deleteExpiredHolds(nowInAppZone());
        if (removed > 0) {
            log.info("[AUDIT] SLOT_HOLD_EXPIRED_CLEANUP: removed={} expired holds", removed);
        }
    }

    public void broadcastSlotEvent(UUID doctorId, LocalDate date, LocalTime time, String eventType, UUID actorId) {
        if (doctorId == null || date == null) return;
        String topic = "/topic/doctor/" + doctorId + "/slots/" + date;
        Map<String, Object> payload = new HashMap<>();
        payload.put("doctorId", doctorId.toString());
        payload.put("date", date.toString());
        payload.put("time", time != null ? time.toString() : null);
        payload.put("eventType", eventType);
        payload.put("actorId", actorId != null ? actorId.toString() : null);
        payload.put("timestamp", nowInAppZone().toString());
        messagingTemplate.convertAndSend(topic, payload);
    }
}
