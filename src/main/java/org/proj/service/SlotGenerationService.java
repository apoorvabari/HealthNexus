package org.proj.service;

import lombok.RequiredArgsConstructor;
import org.proj.entity.ClosureEntity;
import org.proj.entity.OperatingHoursEntity;
import org.proj.repository.ClosureRepo;
import org.proj.repository.OperatingHoursRepo;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.*;
import java.util.*;

@Service
@RequiredArgsConstructor
public class SlotGenerationService {

    private final OperatingHoursRepo operatingHoursRepo;
    private final ClosureRepo closureRepo;

    @Value("${app.timezone:Asia/Kolkata}")
    private String appTimezone = "Asia/Kolkata";

    @Value("${app.booking.horizon-days:30}")
    private int bookingHorizonDays = 30;

    @Value("${app.booking.default-start-time:09:00}")
    private String defaultStartTimeStr = "09:00";

    @Value("${app.booking.default-end-time:22:00}")
    private String defaultEndTimeStr = "22:00";

    @Value("${app.booking.default-slot-length-minutes:15}")
    private int defaultSlotLengthMinutes = 15;

    public ZoneId getAppZoneId() {
        return ZoneId.of(appTimezone != null && !appTimezone.isBlank() ? appTimezone.trim() : "Asia/Kolkata");
    }

    public int getBookingHorizonDays() {
        return Math.max(1, bookingHorizonDays);
    }

    public List<LocalTime> generateBookableSlots(
            UUID hospitalId,
            UUID departmentId,
            UUID doctorId,
            LocalDate date,
            Set<LocalTime> unavailableSlots) {
        ZonedDateTime now = ZonedDateTime.now(getAppZoneId());
        return generateBookableSlots(hospitalId, departmentId, doctorId, date, unavailableSlots, now);
    }

    public List<LocalTime> generateBookableSlots(
            UUID hospitalId,
            UUID departmentId,
            UUID doctorId,
            LocalDate date,
            Set<LocalTime> unavailableSlots,
            ZonedDateTime nowInAppZone) {

        LocalDate today = nowInAppZone.toLocalDate();
        LocalDate maxDate = today.plusDays(getBookingHorizonDays());
        if (date.isBefore(today) || date.isAfter(maxDate)) {
            return List.of();
        }

        List<ClosureEntity> closures = (hospitalId != null)
                ? closureRepo.findActiveClosuresForDate(hospitalId, departmentId, date)
                : List.of();
        for (ClosureEntity c : closures) {
            if (c.getStartTime() == null || c.getEndTime() == null) {
                return List.of(); // Full-day closure
            }
        }

        OperatingHoursEntity hours = resolveOperatingHours(departmentId, doctorId, date.getDayOfWeek());
        List<LocalTime> rawSlots = generateSlotsForOperatingHours(hours);

        Set<LocalTime> blocked = unavailableSlots != null ? unavailableSlots : Set.of();
        LocalTime nowTime = nowInAppZone.toLocalTime();
        boolean isToday = date.isEqual(today);

        List<LocalTime> result = new ArrayList<>();
        for (LocalTime slot : rawSlots) {
            if (isToday && !slot.isAfter(nowTime)) {
                continue;
            }
            if (blocked.contains(slot)) {
                continue;
            }
            if (isClosedAt(slot, closures)) {
                continue;
            }
            result.add(slot);
        }
        return result;
    }

    public OperatingHoursEntity resolveOperatingHours(UUID departmentId, UUID doctorId, DayOfWeek dayOfWeek) {
        if (departmentId != null && doctorId != null) {
            Optional<OperatingHoursEntity> docMatch = pickForDay(
                    operatingHoursRepo.findByDepartmentIdAndDoctorIdAndActiveTrue(departmentId, doctorId),
                    dayOfWeek);
            if (docMatch.isPresent()) {
                return docMatch.get();
            }
        }
        if (departmentId != null) {
            Optional<OperatingHoursEntity> deptMatch = pickForDay(
                    operatingHoursRepo.findByDepartmentIdAndDoctorIdIsNullAndActiveTrue(departmentId),
                    dayOfWeek);
            if (deptMatch.isPresent()) {
                return deptMatch.get();
            }
        }
        return OperatingHoursEntity.builder()
                .mode(OperatingHoursEntity.OperatingMode.SET_HOURS)
                .startTime(LocalTime.parse(defaultStartTimeStr))
                .endTime(LocalTime.parse(defaultEndTimeStr))
                .slotLengthMinutes(defaultSlotLengthMinutes)
                .build();
    }

    public List<LocalTime> generateSlotsForOperatingHours(OperatingHoursEntity hours) {
        int step = (hours.getSlotLengthMinutes() != null && hours.getSlotLengthMinutes() > 0)
                ? hours.getSlotLengthMinutes()
                : defaultSlotLengthMinutes;

        if (hours.getMode() == OperatingHoursEntity.OperatingMode.ALL_DAY_24X7) {
            return generateRange(0, 24 * 60, step);
        }

        LocalTime start = hours.getStartTime() != null ? hours.getStartTime() : LocalTime.parse(defaultStartTimeStr);
        LocalTime end = hours.getEndTime() != null ? hours.getEndTime() : LocalTime.parse(defaultEndTimeStr);

        int startMin = start.getHour() * 60 + start.getMinute();
        int endMin = end.getHour() * 60 + end.getMinute();

        if (startMin == endMin) {
            return generateRange(0, 24 * 60, step);
        }
        if (startMin < endMin) {
            return generateRange(startMin, endMin, step);
        }
        // Overnight window crossing midnight (e.g., 22:00 to 06:00):
        // Slots on this calendar day are [00:00 .. end) union [start .. 24:00)
        List<LocalTime> slots = new ArrayList<>();
        slots.addAll(generateRange(0, endMin, step));
        slots.addAll(generateRange(startMin, 24 * 60, step));
        return slots;
    }

    private List<LocalTime> generateRange(int fromMinutesInclusive, int toMinutesExclusive, int stepMinutes) {
        List<LocalTime> slots = new ArrayList<>();
        for (int m = fromMinutesInclusive; m + stepMinutes <= toMinutesExclusive; m += stepMinutes) {
            slots.add(LocalTime.of(m / 60, m % 60));
        }
        return slots;
    }

    private Optional<OperatingHoursEntity> pickForDay(List<OperatingHoursEntity> rows, DayOfWeek dayOfWeek) {
        if (rows == null || rows.isEmpty()) {
            return Optional.empty();
        }
        return rows.stream()
                .filter(r -> dayOfWeek.equals(r.getDayOfWeek()))
                .findFirst()
                .or(() -> rows.stream().filter(r -> r.getDayOfWeek() == null).findFirst());
    }

    private boolean isClosedAt(LocalTime slot, List<ClosureEntity> closures) {
        for (ClosureEntity c : closures) {
            if (c.getStartTime() != null && c.getEndTime() != null) {
                if (!slot.isBefore(c.getStartTime()) && slot.isBefore(c.getEndTime())) {
                    return true;
                }
            }
        }
        return false;
    }
}
