package org.proj.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.proj.entity.ConsultationSessionEntity.TimerResult;
import org.proj.repository.AppointmentRepo;
import org.proj.repository.ConsultationSessionRepo;
import org.proj.repository.DoctorDutyStatusRepo;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.time.Duration;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
class ConsultationTimerServiceTest {

    @Mock private ConsultationSessionRepo sessionRepo;
    @Mock private DoctorDutyStatusRepo dutyStatusRepo;
    @Mock private AppointmentRepo appointmentRepo;
    @Mock private SlotGenerationService slotGenerationService;
    @Mock private SimpMessagingTemplate messagingTemplate;

    private ConsultationTimerService service;

    @BeforeEach
    void setUp() {
        service = new ConsultationTimerService(
                sessionRepo, dutyStatusRepo, appointmentRepo, slotGenerationService, messagingTemplate);
    }

    @Test
    void classifiesBoundaryDurationsAccurately() {
        assertEquals(TimerResult.EARLY, service.classifyDuration(Duration.ofSeconds(9 * 60 + 59), 10, 15));
        assertEquals(TimerResult.ON_TIME, service.classifyDuration(Duration.ofMinutes(10), 10, 15));
        assertEquals(TimerResult.ON_TIME, service.classifyDuration(Duration.ofMinutes(15), 10, 15));
        assertEquals(TimerResult.OVERRUN, service.classifyDuration(Duration.ofSeconds(15 * 60 + 1), 10, 15));
    }

    @Test
    void recalculatesWaitingQueueAndFlagsPastClosingTime() {
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        LocalTime now = LocalTime.of(21, 50);
        LocalTime closing = LocalTime.of(22, 0);

        List<ConsultationTimerService.WaitingPatientEstimate> estimates =
                service.recalculateWaitingQueue(now, 5, 15, closing, List.of(a1, a2));

        assertEquals(2, estimates.size());
        assertEquals(LocalTime.of(21, 55), estimates.get(0).estimatedStartTime());
        assertFalse(estimates.get(0).pastClosingTime());
        assertEquals(LocalTime.of(22, 10), estimates.get(1).estimatedStartTime());
        assertTrue(estimates.get(1).pastClosingTime());
    }
}
