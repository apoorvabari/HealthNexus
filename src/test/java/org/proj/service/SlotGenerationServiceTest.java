package org.proj.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.proj.entity.ClosureEntity;
import org.proj.entity.OperatingHoursEntity;
import org.proj.repository.ClosureRepo;
import org.proj.repository.OperatingHoursRepo;

import java.time.*;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SlotGenerationServiceTest {

    @Mock
    private OperatingHoursRepo operatingHoursRepo;

    @Mock
    private ClosureRepo closureRepo;

    private SlotGenerationService service;
    private final UUID hospitalId = UUID.randomUUID();
    private final UUID deptId = UUID.randomUUID();
    private final UUID doctorId = UUID.randomUUID();
    private final ZoneId ist = ZoneId.of("Asia/Kolkata");

    @BeforeEach
    void setUp() {
        service = new SlotGenerationService(operatingHoursRepo, closureRepo);
    }

    @Test
    void generatesAllDay24x7Slots() {
        OperatingHoursEntity hours = OperatingHoursEntity.builder()
                .mode(OperatingHoursEntity.OperatingMode.ALL_DAY_24X7)
                .slotLengthMinutes(15)
                .build();

        List<LocalTime> slots = service.generateSlotsForOperatingHours(hours);
        assertEquals(96, slots.size());
        assertEquals(LocalTime.of(0, 0), slots.get(0));
        assertEquals(LocalTime.of(23, 45), slots.get(slots.size() - 1));
    }

    @Test
    void generatesSetHours0900To2200() {
        OperatingHoursEntity hours = OperatingHoursEntity.builder()
                .mode(OperatingHoursEntity.OperatingMode.SET_HOURS)
                .startTime(LocalTime.of(9, 0))
                .endTime(LocalTime.of(22, 0))
                .slotLengthMinutes(15)
                .build();

        List<LocalTime> slots = service.generateSlotsForOperatingHours(hours);
        assertEquals(52, slots.size());
        assertEquals(LocalTime.of(9, 0), slots.get(0));
        assertEquals(LocalTime.of(21, 45), slots.get(slots.size() - 1));
    }

    @Test
    void generatesOvernight2200To0600CrossingMidnight() {
        OperatingHoursEntity hours = OperatingHoursEntity.builder()
                .mode(OperatingHoursEntity.OperatingMode.SET_HOURS)
                .startTime(LocalTime.of(22, 0))
                .endTime(LocalTime.of(6, 0))
                .slotLengthMinutes(30)
                .build();

        List<LocalTime> slots = service.generateSlotsForOperatingHours(hours);
        // 00:00..05:30 (12 slots) + 22:00..23:30 (4 slots) = 16 slots
        assertEquals(16, slots.size());
        assertEquals(LocalTime.of(0, 0), slots.get(0));
        assertTrue(slots.contains(LocalTime.of(5, 30)));
        assertFalse(slots.contains(LocalTime.of(6, 0)));
        assertTrue(slots.contains(LocalTime.of(22, 0)));
        assertEquals(LocalTime.of(23, 30), slots.get(slots.size() - 1));
    }

    @Test
    void enforces30DayHorizonAndPastSlotFilteringInIst() {
        ZonedDateTime now = ZonedDateTime.of(2026, 12, 7, 18, 10, 0, 0, ist);
        when(closureRepo.findActiveClosuresForDate(any(), any(), any())).thenReturn(List.of());
        when(operatingHoursRepo.findByDepartmentIdAndDoctorIdAndActiveTrue(deptId, doctorId)).thenReturn(List.of());
        when(operatingHoursRepo.findByDepartmentIdAndDoctorIdIsNullAndActiveTrue(deptId)).thenReturn(List.of());

        // Past day -> empty
        assertTrue(service.generateBookableSlots(hospitalId, deptId, doctorId, LocalDate.of(2026, 12, 6), Set.of(), now).isEmpty());
        // Beyond 30-day horizon -> empty
        assertTrue(service.generateBookableSlots(hospitalId, deptId, doctorId, LocalDate.of(2026, 12, 7).plusDays(31), Set.of(), now).isEmpty());
        // Today at 18:10 -> first bookable slot is 18:15, last is 21:45
        List<LocalTime> todaySlots = service.generateBookableSlots(hospitalId, deptId, doctorId, LocalDate.of(2026, 12, 7), Set.of(LocalTime.of(18, 30)), now);
        assertEquals(LocalTime.of(18, 15), todaySlots.get(0));
        assertFalse(todaySlots.contains(LocalTime.of(18, 30)));
        assertEquals(LocalTime.of(21, 45), todaySlots.get(todaySlots.size() - 1));
    }

    @Test
    void excludesFullDayAndPartialDayClosures() {
        ZonedDateTime now = ZonedDateTime.of(2026, 12, 7, 8, 0, 0, 0, ist);
        LocalDate tomorrow = LocalDate.of(2026, 12, 8);

        // Full-day closure
        when(closureRepo.findActiveClosuresForDate(hospitalId, deptId, tomorrow))
                .thenReturn(List.of(ClosureEntity.builder().hospitalId(hospitalId).startDate(tomorrow).endDate(tomorrow).build()));
        assertTrue(service.generateBookableSlots(hospitalId, deptId, doctorId, tomorrow, Set.of(), now).isEmpty());

        // Partial-day closure 12:00-14:00
        when(closureRepo.findActiveClosuresForDate(hospitalId, deptId, tomorrow))
                .thenReturn(List.of(ClosureEntity.builder()
                        .hospitalId(hospitalId)
                        .startDate(tomorrow)
                        .endDate(tomorrow)
                        .startTime(LocalTime.of(12, 0))
                        .endTime(LocalTime.of(14, 0))
                        .build()));
        when(operatingHoursRepo.findByDepartmentIdAndDoctorIdAndActiveTrue(deptId, doctorId)).thenReturn(List.of());
        when(operatingHoursRepo.findByDepartmentIdAndDoctorIdIsNullAndActiveTrue(deptId)).thenReturn(List.of());

        List<LocalTime> slots = service.generateBookableSlots(hospitalId, deptId, doctorId, tomorrow, Set.of(), now);
        assertTrue(slots.contains(LocalTime.of(11, 45)));
        assertFalse(slots.contains(LocalTime.of(12, 0)));
        assertFalse(slots.contains(LocalTime.of(13, 45)));
        assertTrue(slots.contains(LocalTime.of(14, 0)));
    }
}
