package org.proj.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.proj.entity.SlotHoldEntity;
import org.proj.exception.SlotConflictException;
import org.proj.repository.SlotHoldRepo;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SlotConcurrencyTest {

    @Mock private SlotHoldRepo slotHoldRepo;
    @Mock private SlotGenerationService slotGenerationService;
    @Mock private SimpMessagingTemplate messagingTemplate;

    @Test
    void tenConcurrentRequestsForSameSlotProduceExactlyOneWinner() throws InterruptedException {
        when(slotGenerationService.getAppZoneId()).thenReturn(ZoneId.of("Asia/Kolkata"));
        when(slotHoldRepo.findByDoctorIdAndSlotDateAndSlotTime(any(), any(), any())).thenReturn(Optional.empty());

        AtomicInteger dbInserts = new AtomicInteger(0);
        when(slotHoldRepo.saveAndFlush(any(SlotHoldEntity.class))).thenAnswer(inv -> {
            if (dbInserts.incrementAndGet() == 1) {
                SlotHoldEntity e = inv.getArgument(0);
                e.setId(UUID.randomUUID());
                return e;
            }
            throw new DataIntegrityViolationException("Duplicate entry for uk_slot_hold_doctor_date_time");
        });

        SlotHoldService service = new SlotHoldService(slotHoldRepo, slotGenerationService, messagingTemplate);
        UUID doctorId = UUID.randomUUID();
        LocalDate date = LocalDate.of(2026, 12, 8);
        LocalTime time = LocalTime.of(10, 0);

        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger(0);
        AtomicInteger conflicts = new AtomicInteger(0);

        for (int i = 0; i < threads; i++) {
            final UUID patientId = UUID.randomUUID();
            pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    service.holdSlot(doctorId, date, time, patientId);
                    successes.incrementAndGet();
                } catch (SlotConflictException e) {
                    conflicts.incrementAndGet();
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            });
        }

        ready.await();
        start.countDown();
        pool.shutdown();
        pool.awaitTermination(5, TimeUnit.SECONDS);

        assertEquals(1, successes.get(), "Exactly one concurrent request should win the slot");
        assertEquals(9, conflicts.get(), "The other 9 requests should receive SlotConflictException (409)");
    }
}
