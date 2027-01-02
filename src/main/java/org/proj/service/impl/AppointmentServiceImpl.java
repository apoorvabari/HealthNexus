package org.proj.service.impl;

import lombok.RequiredArgsConstructor;
import org.proj.dto.AppointmentRequest;
import org.proj.dto.PatientAppointmentRequest;
import org.proj.dto.AppointmentResponse;
import org.proj.entity.AppointmentEntity;
import org.proj.entity.DepartmentEntity;
import org.proj.entity.DoctorEntity;
import org.proj.entity.HospitalEntity;
import org.proj.entity.NotificationEntity.NotificationType;
import org.proj.entity.PatientConsentEntity.ConsentType;
import org.proj.entity.PatientEntity;
import org.proj.entity.ReceptionistEntity;
import org.proj.entity.UserEntity;
import org.proj.mapper.AppointmentMapper;
import org.proj.repository.AppointmentRepo;
import org.proj.repository.ReceptionistRepo;
import org.proj.security.SecurityUtils;
import org.proj.service.AppointmentService;
import org.proj.service.DepartmentService;
import org.proj.service.DoctorService;
import org.proj.service.NotificationService;
import org.proj.service.PatientConsentService;
import org.proj.service.PatientService;
import org.proj.service.ReceptionistService;
import org.proj.service.DoctorHospitalAffiliationService;
import org.proj.service.TenantContextService;
import org.proj.service.communication.TwilioCommunicationService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AppointmentServiceImpl implements AppointmentService {

    private final AppointmentRepo appointmentRepo;
    private final ReceptionistRepo receptionistRepo;
    private final DepartmentService departmentService;
    private final DoctorService doctorService;
    private final PatientService patientService;
    private final ReceptionistService receptionistService;
    private final AppointmentMapper appointmentMapper;
    private final NotificationService notificationService;
    private final PatientConsentService patientConsentService;
    private final TenantContextService tenantContextService;
    private final DoctorHospitalAffiliationService affiliationService;
    private final TwilioCommunicationService twilioService;
    private final org.proj.service.SlotGenerationService slotGenerationService;
    private final org.proj.service.SlotHoldService slotHoldService;
    private final org.proj.repository.QueueRepo queueRepo;

    @Override
    @Transactional
    public AppointmentResponse createAppointment(AppointmentRequest request) {
        try {
            UserEntity currentUser = SecurityUtils.getCurrentUser();

            UUID currentHospitalId = tenantContextService.getCurrentUserHospitalId();

            if (currentHospitalId == null && SecurityUtils.isPatient() && request.getHospitalId() != null) {
                currentHospitalId = request.getHospitalId();
            }

            if (currentHospitalId == null) {
                throw new AccessDeniedException("Hospital context is required");
            }

            request.setHospitalId(currentHospitalId);

            if (request.getAppointmentType() == null) {
                throw new IllegalArgumentException("Appointment type is required");
            }

            if (request.getAppointmentType() == AppointmentEntity.AppointmentType.WALK_IN) {
                // Walk-ins do not consume a predefined appointment slot.
                // Their planned time is recorded as the server's current time only
                // because the database field is non-null; queue position is determined
                // later by the check-in/queue workflow.
                if (!LocalDate.now().equals(request.getAppointmentDate())) {
                    throw new IllegalArgumentException(
                            "Walk-in appointments can only be registered for today");
                }
                request.setAppointmentTime(LocalTime.now().withSecond(0).withNano(0));
            } else if (request.getAppointmentTime() == null) {
                throw new IllegalArgumentException(
                        "Appointment time is required for scheduled appointments");
            }

            DoctorEntity doctor =
                    doctorService.findDoctorById(request.getDoctorId());

            DepartmentEntity department = doctor.getDepartment();
            if (department == null) {
                throw new IllegalArgumentException(
                        "Selected doctor is not assigned to any department. Please contact hospital admin.");
            }
            if (department.getHospital() == null) {
                throw new IllegalArgumentException(
                        "Doctor's department does not belong to any hospital.");
            }

            HospitalEntity hospital = department.getHospital();
            if (!SecurityUtils.isPatient() && !hospital.getId().equals(currentHospitalId)) {
                throw new IllegalArgumentException(
                        "Department does not belong to the selected hospital");
            }
            request.setDepartmentId(department.getId());
            request.setHospitalId(hospital.getId());

            // 2. Active Duty Location Interception: Check if doctor is physically active at another hospital
            java.util.Optional<org.proj.entity.DoctorHospitalAffiliationEntity> activeDutyOpt =
                    affiliationService.findActiveDutyAffiliation(doctor.getId());

            if (activeDutyOpt.isPresent()) {
                org.proj.entity.DoctorHospitalAffiliationEntity activeAffiliation = activeDutyOpt.get();
                UUID activeHospId = activeAffiliation.getHospital().getId();

                if (!activeHospId.equals(hospital.getId())) {
                    java.util.Optional<org.proj.entity.ReceptionistEntity> recOpt =
                            receptionistRepo.findByHospitalId(hospital.getId()).stream().findFirst();

                    String recPhone = recOpt.map(r -> r.getAccount() != null ? r.getAccount().getPhoneNumber() : null)
                            .orElse(hospital.getPhoneNumber());
                    String recEmail = recOpt.map(r -> r.getAccount() != null ? r.getAccount().getEmail() : null)
                            .orElse(hospital.getEmail());

                    String docName = doctor.getAccount() != null ? doctor.getAccount().getFullName() : "Doctor";

                    throw new org.proj.exception.DoctorLocationConflictException(
                            org.proj.dto.DoctorLocationConflictResponse.builder()
                                    .errorCode("DOCTOR_LOCATION_MISMATCH")
                                    .message("Dr. " + docName + " is currently on active duty at "
                                            + activeAffiliation.getHospital().getHospitalName()
                                            + ", not " + hospital.getHospitalName() + ".")
                                    .doctorId(doctor.getId())
                                    .doctorName(docName)
                                    .requestedHospitalId(hospital.getId())
                                    .requestedHospitalName(hospital.getHospitalName())
                                    .activeHospitalId(activeAffiliation.getHospital().getId())
                                    .activeHospitalName(activeAffiliation.getHospital().getHospitalName())
                                    .activeDepartmentId(activeAffiliation.getDepartment().getId())
                                    .activeDepartmentName(activeAffiliation.getDepartment().getDepartmentName())
                                    .receptionistPhone(recPhone)
                                    .receptionistEmail(recEmail)
                                    .build()
                    );
                }
            }

            // 3. Fallback check for single-hospital setups: Ensure doctor belongs to selected hospital if no affiliations exist
            boolean hasAffiliationAtRequested = affiliationService.findAffiliation(doctor.getId(), hospital.getId()).isPresent();
            if (!hasAffiliationAtRequested && doctor.getHospital() != null && !doctor.getHospital().getId().equals(hospital.getId())) {
                throw new IllegalArgumentException("Doctor does not belong to the selected hospital");
            }

            PatientEntity patient =
                    patientService.findPatientById(request.getPatientId());

            if (SecurityUtils.isPatient()) {

                if (patient.getAccount() == null
                        || !patient.getAccount().getId()
                        .equals(currentUser.getId())) {

                    throw new AccessDeniedException(
                            "You are not authorized to book an appointment for another patient"
                    );
                }
            }

            if ("DOCTOR".equalsIgnoreCase(
                    SecurityUtils.getCurrentUser().getRole().getRoleName())) {

                DoctorEntity currentDoctor =
                        doctorService.findDoctorEntityByAccountId(currentUser.getId())
                                .orElseThrow(() ->
                                        new AccessDeniedException(
                                                "Doctor profile not found"
                                        ));

                if (!currentDoctor.getId().equals(doctor.getId())) {
                    throw new AccessDeniedException(
                            "Doctors can only book appointments for themselves"
                    );
                }
            }

            ReceptionistEntity receptionist = null;

            String currentRole =
                    currentUser.getRole() != null
                            ? currentUser.getRole().getRoleName()
                            : "";

            if ("RECEPTIONIST".equalsIgnoreCase(currentRole)) {

                receptionist =
                        receptionistService
                                .findReceptionistEntityByAccountId(
                                        currentUser.getId()
                                )
                                .orElseThrow(() ->
                                        new AccessDeniedException(
                                                "Receptionist profile not found"
                                        ));

                if (receptionist.getHospital() == null
                        || !currentHospitalId.equals(
                                receptionist.getHospital().getId())) {

                    throw new AccessDeniedException(
                            "Receptionist does not belong to your hospital"
                    );
                }

                /*
                 * Never trust receptionist ID from frontend.
                 * The authenticated receptionist is the source of truth.
                 */
                request.setBookedByReceptionistId(
                        receptionist.getId()
                );

            } else if (request.getBookedByReceptionistId() != null) {

                receptionist =
                        receptionistService.findReceptionistById(
                                request.getBookedByReceptionistId()
                        );

                if (receptionist.getHospital() == null
                        || !currentHospitalId.equals(
                                receptionist.getHospital().getId())) {

                    throw new AccessDeniedException(
                            "Receptionist does not belong to your hospital"
                    );
                }
            }

            // For single-hospital doctors without separate affiliation, align if matching
            if (doctor.getHospital() != null && !hasAffiliationAtRequested) {
                currentHospitalId = doctor.getHospital().getId();
                hospital = doctor.getHospital();
            }

            if (doctor.getDepartment() != null && !hasAffiliationAtRequested) {
                department = doctor.getDepartment();
            }

            if (!SecurityUtils.isPatient() && (department.getHospital() == null
                    || !currentHospitalId.equals(
                    department.getHospital().getId()))) {

                throw new AccessDeniedException(
                        "Department does not belong to your hospital"
                );
            }

            if (!SecurityUtils.isPatient() && !hasAffiliationAtRequested && (doctor.getHospital() == null
                    || !currentHospitalId.equals(
                    doctor.getHospital().getId()))) {

                throw new AccessDeniedException(
                        "Doctor does not belong to your hospital"
                );
            }

            if (doctor.getAccount() != null
                    && (Boolean.FALSE.equals(doctor.getAccount().getIsActive())
                    || Boolean.TRUE.equals(doctor.getAccount().getIsDeleted()))) {
                throw new IllegalArgumentException(
                        "This doctor is currently blocked and unavailable for booking appointments.");
            }

            if (doctor.getVerificationStatus() != DoctorEntity.VerificationStatus.APPROVED
                    || doctor.getStatus() != DoctorEntity.DoctorStatus.ACTIVE) {
                throw new IllegalArgumentException(
                        "Doctor is not currently available for appointment booking");
            }

            UUID targetDeptId = department.getId();
            boolean doctorMatchesDept = (doctor.getDepartment() != null && doctor.getDepartment().getId().equals(targetDeptId))
                    || affiliationService.findAffiliation(doctor.getId(), hospital.getId())
                            .map(aff -> aff.getDepartment() != null && aff.getDepartment().getId().equals(targetDeptId))
                            .orElse(false);

            if (!doctorMatchesDept) {
                throw new IllegalArgumentException(
                        "Doctor does not belong to the selected department"
                );
            }

            if (!SecurityUtils.isPatient() && (patient.getHospital() == null
                    || !currentHospitalId.equals(
                    patient.getHospital().getId()))) {

                throw new AccessDeniedException(
                        "Patient does not belong to your hospital"
                );
            }

            if (request.getAppointmentType() != AppointmentEntity.AppointmentType.WALK_IN
                    && appointmentRepo.existsByDoctorIdAndAppointmentDateAndAppointmentTimeAndHospitalIdAndAppointmentStatusNot(
                            doctor.getId(),
                            request.getAppointmentDate(),
                            request.getAppointmentTime(),
                            currentHospitalId,
                            AppointmentEntity.AppointmentStatus.CANCELLED)) {

                throw new IllegalArgumentException(
                        "Doctor is not available at the selected date and time"
                );
            }

            patientConsentService.verifyConsentForDoctor(
                    patient.getId(),
                    doctor.getId(),
                    ConsentType.APPOINTMENT_BOOKING,
                    null
            );

            AppointmentEntity appointment =
                    appointmentMapper.toEntity(
                            request,
                            hospital,
                            department,
                            doctor,
                            patient,
                            receptionist
                    );

            String appointmentNumber;

            do {
                appointmentNumber =
                        generateAppointmentCode(
                                request.getAppointmentDate()
                        );
            } while (
                    appointmentRepo.existsByAppointmentNumber(
                            appointmentNumber
                    )
            );

            appointment.setAppointmentNumber(appointmentNumber);

            AppointmentEntity savedAppointment;
            try {
                savedAppointment = appointmentRepo.saveAndFlush(appointment);
            } catch (DataIntegrityViolationException ex) {
                throw new org.proj.exception.SlotConflictException(
                        "This slot was just booked. Please choose another time.");
            }
            if (savedAppointment.getDoctor() != null && savedAppointment.getAppointmentDate() != null
                    && savedAppointment.getAppointmentTime() != null) {
                if (savedAppointment.getPatient() != null) {
                    slotHoldService.releaseHold(
                            savedAppointment.getDoctor().getId(),
                            savedAppointment.getAppointmentDate(),
                            savedAppointment.getAppointmentTime(),
                            savedAppointment.getPatient().getId());
                }
                slotHoldService.broadcastSlotEvent(
                        savedAppointment.getDoctor().getId(),
                        savedAppointment.getAppointmentDate(),
                        savedAppointment.getAppointmentTime(),
                        "BOOKED",
                        savedAppointment.getPatient() != null ? savedAppointment.getPatient().getId() : null);
            }

            try {
                notifyAppointmentBooked(savedAppointment);
            } catch (Exception ex) {
                org.slf4j.LoggerFactory.getLogger(AppointmentServiceImpl.class)
                        .warn("Appointment {} saved, but notification dispatch failed: {}",
                                savedAppointment.getAppointmentNumber(), ex.getMessage());
            }

            AppointmentResponse response =
                    appointmentMapper.toResponse(savedAppointment);

            response.setMessage("Appointment booked successfully");

            return response;

        } catch (AccessDeniedException | IllegalArgumentException
                | org.proj.exception.SlotConflictException
                | org.proj.exception.DoctorLocationConflictException e) {
            throw e;

        } catch (Exception e) {
            throw new RuntimeException(
                    "Unable to book appointment: " + e.getMessage(), e
            );
        }
    }

    @Override
    @Transactional(readOnly = true)
    public AppointmentResponse getAppointmentById(UUID id) {

        try {

            if (id == null) {
                throw new IllegalArgumentException(
                        "Appointment Id is required"
                );
            }

            UserEntity currentUser =
                    SecurityUtils.getCurrentUser();

            AppointmentEntity appointment;

            if (SecurityUtils.isPatient()) {

                PatientEntity patient =
                        patientService.findPatientByAccountId(
                                currentUser.getId()
                        );

                appointment =
                        appointmentRepo
                                .findByIdAndHospitalId(
                                        id,
                                        patient.getHospital().getId()
                                )
                                .orElseThrow(() -> {
                                    if (appointmentRepo.existsById(id)) {
                                        return new AccessDeniedException("Access denied");
                                    }
                                    return new IllegalArgumentException("Appointment not found");
                                });

                if (appointment.getPatient() == null
                        || appointment.getPatient().getAccount() == null
                        || !appointment.getPatient()
                        .getAccount()
                        .getId()
                        .equals(currentUser.getId())) {

                    throw new AccessDeniedException(
                            "You are not authorized to view this appointment"
                    );
                }

            } else {

                UUID hospitalId =
                        requireCurrentHospital();

                appointment =
                        appointmentRepo
                                .findByIdAndHospitalId(id, hospitalId)
                                .orElseThrow(() -> {
                                    if (appointmentRepo.existsById(id)) {
                                        return new AccessDeniedException("Access denied");
                                    }
                                    return new IllegalArgumentException("Appointment not found");
                                });
            }

            if ("DOCTOR".equalsIgnoreCase(
                    SecurityUtils.getCurrentUser().getRole().getRoleName())) {

                DoctorEntity doctor =
                        doctorService
                                .findDoctorEntityByAccountId(
                                        currentUser.getId()
                                )
                                .orElseThrow(() ->
                                        new AccessDeniedException(
                                                "Doctor profile not found"
                                        ));

                if (appointment.getDoctor() == null
                        || !appointment.getDoctor()
                        .getId()
                        .equals(doctor.getId())) {

                    throw new AccessDeniedException(
                            "You are not authorized to view another doctor's appointments"
                    );
                }
            }

            return appointmentMapper.toResponse(appointment);

        } catch (AccessDeniedException e) {
            throw e;

        } catch (IllegalArgumentException e) {
            throw e;

        } catch (Exception e) {
            throw new RuntimeException(
                    "Unable to fetch appointment.", e
            );
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<AppointmentResponse> getAllAppointments() {

        try {

            UUID hospitalId =
                    tenantContextService.getCurrentUserHospitalId();

            if (hospitalId == null) {
                throw new AccessDeniedException(
                        "Tenant hospital context is required"
                );
            }

            return appointmentRepo
                    .findByHospitalId(hospitalId)
                    .stream()
                    .map(appointmentMapper::toResponse)
                    .toList();

        } catch (AccessDeniedException e) {
            throw e;

        } catch (Exception e) {
            throw new RuntimeException(
                    "Unable to fetch appointment list.", e
            );
        }
    }

    @Override
    @Transactional
    public AppointmentResponse updateAppointment(
            UUID id,
            AppointmentRequest request) {

        try {

            if (id == null) {
                throw new IllegalArgumentException(
                        "Appointment Id is required"
                );
            }

            UUID currentHospitalId =
                    requireCurrentHospital();

            UserEntity currentUser =
                    SecurityUtils.getCurrentUser();

            AppointmentEntity appointment =
                    appointmentRepo
                            .findByIdAndHospitalId(
                                    id,
                                    currentHospitalId
                            )
                            .orElseThrow(() -> {
                                    if (appointmentRepo.existsById(id)) {
                                        return new AccessDeniedException("Access denied");
                                    }
                                    return new IllegalArgumentException("Appointment not found");
                                });

            if (SecurityUtils.isPatient()) {

                if (appointment.getPatient() == null
                        || appointment.getPatient().getAccount() == null
                        || !appointment.getPatient()
                        .getAccount()
                        .getId()
                        .equals(currentUser.getId())) {

                    throw new AccessDeniedException(
                            "You are not authorized to update this appointment"
                    );
                }

                if (request.getHospitalId() != null
                        && !request.getHospitalId()
                        .equals(currentHospitalId)) {

                    throw new AccessDeniedException(
                            "Patients cannot change the hospital of an appointment"
                    );
                }

                if (request.getDepartmentId() != null
                        && !request.getDepartmentId()
                        .equals(
                                appointment.getDepartment().getId()
                        )) {

                    throw new AccessDeniedException(
                            "Patients cannot change the department of an appointment"
                    );
                }

                if (request.getDoctorId() != null
                        && !request.getDoctorId()
                        .equals(
                                appointment.getDoctor().getId()
                        )) {

                    throw new AccessDeniedException(
                            "Patients cannot change the doctor of an appointment"
                    );
                }

                if (request.getPatientId() != null
                        && !request.getPatientId()
                        .equals(
                                appointment.getPatient().getId()
                        )) {

                    throw new AccessDeniedException(
                            "Patients cannot change the patient of an appointment"
                    );
                }

                if (request.getAppointmentStatus() != null
                        && request.getAppointmentStatus()
                        != appointment.getAppointmentStatus()) {

                    throw new AccessDeniedException(
                            "Patients cannot change the status of an appointment"
                    );
                }
            }

            if ("DOCTOR".equalsIgnoreCase(
                    SecurityUtils.getCurrentUser().getRole().getRoleName())) {

                DoctorEntity currentDoctor =
                        doctorService
                                .findDoctorEntityByAccountId(
                                        currentUser.getId()
                                )
                                .orElseThrow(() ->
                                        new AccessDeniedException(
                                                "Doctor profile not found"
                                        ));

                if (appointment.getDoctor() == null
                        || !appointment.getDoctor()
                        .getId()
                        .equals(currentDoctor.getId())) {

                    throw new AccessDeniedException(
                            "Doctors can only update their own appointments"
                    );
                }
            }

            if ("RECEPTIONIST".equalsIgnoreCase(
                    SecurityUtils.getCurrentUser().getRole().getRoleName())) {

                ReceptionistEntity receptionist =
                        receptionistService
                                .findReceptionistEntityByAccountId(
                                        currentUser.getId()
                                )
                                .orElseThrow(() ->
                                        new AccessDeniedException(
                                                "Receptionist profile not found"
                                        ));

                if (receptionist.getHospital() == null
                        || !currentHospitalId.equals(
                        receptionist.getHospital().getId())) {

                    throw new AccessDeniedException(
                            "You are not authorized to update appointments outside your hospital"
                    );
                }
            }

            if (request.getHospitalId() != null
                    && !request.getHospitalId()
                    .equals(currentHospitalId)) {

                throw new AccessDeniedException(
                        "You cannot move an appointment to a different hospital"
                );
            }

            HospitalEntity hospital =
                    appointment.getHospital();

            DepartmentEntity department =
                    appointment.getDepartment();

            if (request.getDepartmentId() != null
                    && !request.getDepartmentId()
                    .equals(department.getId())) {

                department =
                        departmentService.findDepartmentById(
                                request.getDepartmentId()
                        );

                if (department.getHospital() == null
                        || !currentHospitalId.equals(
                        department.getHospital().getId())) {

                    throw new AccessDeniedException(
                            "Department does not belong to your hospital"
                    );
                }
            }

            DoctorEntity doctor =
                    appointment.getDoctor();

            if (request.getDoctorId() != null
                    && !request.getDoctorId()
                    .equals(doctor.getId())) {

                doctor =
                        doctorService.findDoctorById(
                                request.getDoctorId()
                        );

                if (doctor.getHospital() == null
                        || !currentHospitalId.equals(
                        doctor.getHospital().getId())) {

                    throw new AccessDeniedException(
                            "Doctor does not belong to your hospital"
                    );
                }
            }

            PatientEntity patient =
                    appointment.getPatient();

            if (request.getPatientId() != null
                    && !request.getPatientId()
                    .equals(patient.getId())) {

                patient =
                        patientService.findPatientById(
                                request.getPatientId()
                        );

                if (patient.getHospital() == null
                        || !currentHospitalId.equals(
                        patient.getHospital().getId())) {

                    throw new AccessDeniedException(
                            "Patient does not belong to your hospital"
                    );
                }
            }

            if (doctor.getDepartment() == null
                    || !doctor.getDepartment()
                    .getId()
                    .equals(department.getId())) {

                throw new IllegalArgumentException(
                        "Doctor does not belong to the selected department"
                );
            }

            if (doctor.getHospital() == null
                    || !doctor.getHospital()
                    .getId()
                    .equals(currentHospitalId)) {

                throw new AccessDeniedException(
                        "Doctor does not belong to your hospital"
                );
            }

            if (patient.getHospital() == null
                    || !patient.getHospital()
                    .getId()
                    .equals(currentHospitalId)) {

                throw new AccessDeniedException(
                        "Patient does not belong to your hospital"
                );
            }

            ReceptionistEntity receptionist =
                    appointment.getBookedByReceptionist();

            if (request.getBookedByReceptionistId() != null
                    && (receptionist == null
                    || !request.getBookedByReceptionistId()
                    .equals(receptionist.getId()))) {

                receptionist =
                        receptionistService.findReceptionistById(
                                request.getBookedByReceptionistId()
                        );

                if (receptionist.getHospital() == null
                        || !currentHospitalId.equals(
                        receptionist.getHospital().getId())) {

                    throw new AccessDeniedException(
                            "Receptionist does not belong to your hospital"
                    );
                }
            }

            LocalDate targetDate =
                    request.getAppointmentDate() != null
                            ? request.getAppointmentDate()
                            : appointment.getAppointmentDate();

            LocalTime targetTime =
                    request.getAppointmentTime() != null
                            ? request.getAppointmentTime()
                            : appointment.getAppointmentTime();

            if (appointment.getAppointmentType() != AppointmentEntity.AppointmentType.WALK_IN
                    && appointmentRepo
                    .existsByDoctorIdAndAppointmentDateAndAppointmentTimeAndIdNotAndHospitalIdAndAppointmentStatusNot(
                            doctor.getId(),
                            targetDate,
                            targetTime,
                            id,
                            currentHospitalId,
                            AppointmentEntity.AppointmentStatus.CANCELLED)) {

                throw new IllegalArgumentException(
                        "Doctor is not available at the selected date and time"
                );
            }

            appointmentMapper.updateEntity(
                    appointment,
                    request,
                    hospital,
                    department,
                    doctor,
                    patient,
                    receptionist
            );

            appointment.setHospital(hospital);

            AppointmentEntity updatedAppointment =
                    appointmentRepo.save(appointment);

            try {
                notifyAppointmentUpdated(updatedAppointment);
            } catch (Exception ex) {
                org.slf4j.LoggerFactory.getLogger(AppointmentServiceImpl.class)
                        .warn("Appointment {} updated, but notification dispatch failed: {}",
                                updatedAppointment.getAppointmentNumber(), ex.getMessage());
            }

            AppointmentResponse response =
                    appointmentMapper.toResponse(
                            updatedAppointment
                    );

            response.setMessage(
                    "Appointment updated successfully"
            );

            return response;

        } catch (AccessDeniedException e) {
            throw e;

        } catch (IllegalArgumentException e) {
            throw e;

        } catch (Exception e) {
            throw new RuntimeException(
                    "Unable to update appointment.",
                    e
            );
        }
    }

    @Override
    @Transactional
    public AppointmentResponse updateAppointmentAsPatient(
            UUID id,
            PatientAppointmentRequest request) {

        try {

            if (id == null) {
                throw new IllegalArgumentException(
                        "Appointment Id is required"
                );
            }

            UserEntity currentUser =
                    SecurityUtils.getCurrentUser();

            UUID hospitalId =
                    requireCurrentHospital();

            AppointmentEntity appointment =
                    appointmentRepo
                            .findByIdAndHospitalId(
                                    id,
                                    hospitalId
                            )
                            .orElseThrow(() -> {
                                    if (appointmentRepo.existsById(id)) {
                                        return new AccessDeniedException("Access denied");
                                    }
                                    return new IllegalArgumentException("Appointment not found");
                                });

            if (appointment.getPatient() == null
                    || appointment.getPatient().getAccount() == null
                    || !appointment.getPatient()
                    .getAccount()
                    .getId()
                    .equals(currentUser.getId())) {

                throw new AccessDeniedException(
                        "You are not authorized to update this appointment"
                );
            }

            LocalDate targetDate =
                    request.getAppointmentDate() != null
                            ? request.getAppointmentDate()
                            : appointment.getAppointmentDate();

            LocalTime targetTime =
                    request.getAppointmentTime() != null
                            ? request.getAppointmentTime()
                            : appointment.getAppointmentTime();

            if (appointment.getAppointmentType() != AppointmentEntity.AppointmentType.WALK_IN
                    && appointmentRepo
                    .existsByDoctorIdAndAppointmentDateAndAppointmentTimeAndIdNotAndHospitalIdAndAppointmentStatusNot(
                            appointment.getDoctor().getId(),
                            targetDate,
                            targetTime,
                            id,
                            hospitalId,
                            AppointmentEntity.AppointmentStatus.CANCELLED)) {

                throw new IllegalArgumentException(
                        "Doctor is not available at the selected date and time"
                );
            }

            if (request.getAppointmentDate() != null) {
                appointment.setAppointmentDate(
                        request.getAppointmentDate()
                );
            }

            if (request.getAppointmentTime() != null) {
                appointment.setAppointmentTime(
                        request.getAppointmentTime()
                );
            }

            if (request.getConsultationMode() != null) {
                appointment.setConsultationMode(
                        request.getConsultationMode()
                );
            }

            if (request.getRemarks() != null) {
                appointment.setRemarks(
                        request.getRemarks()
                );
            }

            AppointmentEntity updatedAppointment =
                    appointmentRepo.save(appointment);

            try {
                notifyAppointmentUpdated(updatedAppointment);
            } catch (Exception ex) {
                org.slf4j.LoggerFactory.getLogger(AppointmentServiceImpl.class)
                        .warn("Appointment {} updated, but notification dispatch failed: {}",
                                updatedAppointment.getAppointmentNumber(), ex.getMessage());
            }

            AppointmentResponse response =
                    appointmentMapper.toResponse(
                            updatedAppointment
                    );

            response.setMessage(
                    "Appointment updated successfully"
            );

            return response;

        } catch (AccessDeniedException e) {
            throw e;

        } catch (IllegalArgumentException e) {
            throw e;

        } catch (Exception e) {
            throw new RuntimeException(
                    "Unable to update appointment.",
                    e
            );
        }
    }

    @Override
    @Transactional
    public void deleteAppointment(UUID id) {

        try {

            if (id == null) {
                throw new IllegalArgumentException(
                        "Appointment Id is required"
                );
            }

            UUID hospitalId =
                    requireCurrentHospital();

            UserEntity currentUser =
                    SecurityUtils.getCurrentUser();

            AppointmentEntity appointment =
                    appointmentRepo
                            .findByIdAndHospitalId(
                                    id,
                                    hospitalId
                            )
                            .orElseThrow(() -> {
                                    if (appointmentRepo.existsById(id)) {
                                        return new AccessDeniedException("Access denied");
                                    }
                                    return new IllegalArgumentException("Appointment not found");
                                });

            if (SecurityUtils.isPatient()) {

                if (appointment.getPatient() == null
                        || appointment.getPatient().getAccount() == null
                        || !appointment.getPatient()
                        .getAccount()
                        .getId()
                        .equals(currentUser.getId())) {

                    throw new AccessDeniedException(
                            "You are not authorized to cancel this appointment"
                    );
                }
            }

            if ("DOCTOR".equalsIgnoreCase(
                    SecurityUtils.getCurrentUser().getRole().getRoleName())) {

                DoctorEntity doctor =
                        doctorService
                                .findDoctorEntityByAccountId(
                                        currentUser.getId()
                                )
                                .orElseThrow(() ->
                                        new AccessDeniedException(
                                                "Doctor profile not found"
                                        ));

                if (appointment.getDoctor() == null
                        || !appointment.getDoctor()
                        .getId()
                        .equals(doctor.getId())) {

                    throw new AccessDeniedException(
                            "Doctors can only cancel their own appointments"
                    );
                }
            }

            if ("RECEPTIONIST".equalsIgnoreCase(
                    SecurityUtils.getCurrentUser().getRole().getRoleName())) {

                ReceptionistEntity receptionist =
                        receptionistService
                                .findReceptionistEntityByAccountId(
                                        currentUser.getId()
                                )
                                .orElseThrow(() ->
                                        new AccessDeniedException(
                                                "Receptionist profile not found"
                                        ));

                if (receptionist.getHospital() == null
                        || !hospitalId.equals(
                        receptionist.getHospital().getId())) {

                    throw new AccessDeniedException(
                            "You are not authorized to cancel appointments outside your hospital"
                    );
                }
            }

            appointment.setAppointmentStatus(
                    AppointmentEntity.AppointmentStatus.CANCELLED
            );

            appointmentRepo.save(appointment);

            try {
                queueRepo.findByAppointmentId(appointment.getId()).ifPresent(q -> {
                    if (q.getQueueStatus() != org.proj.entity.QueueEntity.QueueStatus.COMPLETED
                            && q.getQueueStatus() != org.proj.entity.QueueEntity.QueueStatus.CANCELLED) {
                        q.setQueueStatus(org.proj.entity.QueueEntity.QueueStatus.CANCELLED);
                        queueRepo.save(q);
                    }
                });
            } catch (Exception ex) {
                org.slf4j.LoggerFactory.getLogger(AppointmentServiceImpl.class)
                        .warn("Queue sync failed for cancelled appointment {}: {}",
                                appointment.getAppointmentNumber(), ex.getMessage());
            }

            notifyAppointmentCancelled(appointment);
            if (appointment.getDoctor() != null && appointment.getAppointmentDate() != null
                    && appointment.getAppointmentTime() != null) {
                slotHoldService.broadcastSlotEvent(
                        appointment.getDoctor().getId(),
                        appointment.getAppointmentDate(),
                        appointment.getAppointmentTime(),
                        "CANCELLED",
                        appointment.getPatient() != null ? appointment.getPatient().getId() : null);
            }

        } catch (AccessDeniedException e) {
            throw e;

        } catch (IllegalArgumentException e) {
            throw e;

        } catch (Exception e) {
            throw new RuntimeException(
                    "Unable to cancel appointment.",
                    e
            );
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<AppointmentResponse> getTodayAppointments() {

        try {

            UUID hospitalId =
                    requireCurrentHospital();

            UserEntity currentUser =
                    SecurityUtils.getCurrentUser();

            if ("DOCTOR".equalsIgnoreCase(
                    SecurityUtils.getCurrentUser().getRole().getRoleName())) {

                DoctorEntity doctor =
                        doctorService
                                .findDoctorEntityByAccountId(
                                        currentUser.getId()
                                )
                                .orElseThrow(() ->
                                        new AccessDeniedException(
                                                "Doctor profile not found"
                                        ));

                return appointmentRepo
                        .findByDoctorIdAndAppointmentDateAndHospitalId(
                                doctor.getId(),
                                LocalDate.now(),
                                hospitalId
                        )
                        .stream()
                        .map(appointmentMapper::toResponse)
                        .toList();
            }

            if (SecurityUtils.isPatient()) {

                PatientEntity patient =
                        patientService.findPatientByAccountId(
                                currentUser.getId()
                        );

                return appointmentRepo
                        .findByPatientIdAndHospitalId(
                                patient.getId(),
                                hospitalId
                        )
                        .stream()
                        .filter(a ->
                                LocalDate.now().equals(
                                        a.getAppointmentDate()
                                ))
                        .map(appointmentMapper::toResponse)
                        .toList();
            }

            return appointmentRepo
                    .findByAppointmentDateAndHospitalId(
                            LocalDate.now(),
                            hospitalId
                    )
                    .stream()
                    .map(appointmentMapper::toResponse)
                    .toList();

        } catch (AccessDeniedException e) {
            throw e;

        } catch (Exception e) {
            throw new RuntimeException(
                    "Unable to fetch today's appointments.",
                    e
            );
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<AppointmentResponse> getAppointmentsByDoctor(
            UUID doctorId) {

        try {

            if (doctorId == null) {
                throw new IllegalArgumentException(
                        "Doctor Id is required"
                );
            }

            UUID hospitalId =
                    requireCurrentHospital();

            UserEntity currentUser =
                    SecurityUtils.getCurrentUser();

            DoctorEntity targetDoctor = doctorService.findDoctorById(doctorId);
            if (targetDoctor.getHospital() == null || !targetDoctor.getHospital().getId().equals(hospitalId)) {
                throw new AccessDeniedException("Doctor does not belong to your hospital");
            }

            if ("DOCTOR".equalsIgnoreCase(
                    SecurityUtils.getCurrentUser().getRole().getRoleName())) {

                DoctorEntity currentDoctor =
                        doctorService
                                .findDoctorEntityByAccountId(
                                        currentUser.getId()
                                )
                                .orElseThrow(() ->
                                        new AccessDeniedException(
                                                "Doctor profile not found"
                                        ));

                if (!currentDoctor.getId().equals(doctorId)) {

                    throw new AccessDeniedException(
                            "You are not authorized to view another doctor's appointments"
                    );
                }
            }

            return appointmentRepo
                    .findByDoctorIdAndHospitalId(
                            doctorId,
                            hospitalId
                    )
                    .stream()
                    .map(appointmentMapper::toResponse)
                    .toList();

        } catch (AccessDeniedException e) {
            throw e;

        } catch (IllegalArgumentException e) {
            throw e;

        } catch (Exception e) {
            throw new RuntimeException(
                    "Unable to fetch doctor's appointments.",
                    e
            );
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<AppointmentResponse> getAppointmentsByPatient(
            UUID patientId) {

        try {

            if (patientId == null) {
                throw new IllegalArgumentException(
                        "Patient Id is required"
                );
            }
            UserEntity currentUser =
                    SecurityUtils.getCurrentUser();

            if (SecurityUtils.isPatient()) {
                PatientEntity patient =
                        patientService.findPatientById(
                                patientId
                        );

                if (patient.getAccount() == null
                        || !patient.getAccount()
                        .getId()
                        .equals(currentUser.getId())) {

                    throw new AccessDeniedException(
                            "You are not authorized to view these appointments"
                    );
                }

                return appointmentRepo
                        .findByPatientId(patientId)
                        .stream()
                        .map(appointmentMapper::toResponse)
                        .toList();
            }

            UUID hospitalId =
                    requireCurrentHospital();

            PatientEntity targetPatient = patientService.findPatientById(patientId);
            if (targetPatient.getHospital() == null || !targetPatient.getHospital().getId().equals(hospitalId)) {
                throw new AccessDeniedException("Patient does not belong to your hospital");
            }

            return appointmentRepo
                    .findByPatientIdAndHospitalId(
                            patientId,
                            hospitalId
                    )
                    .stream()
                    .map(appointmentMapper::toResponse)
                    .toList();

        } catch (AccessDeniedException e) {
            throw e;

        } catch (IllegalArgumentException e) {
            throw e;

        } catch (Exception e) {
            throw new RuntimeException(
                    "Unable to fetch patient's appointments.",
                    e
            );
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<LocalTime> getAvailableSlots(
            UUID doctorId,
            LocalDate date) {

        try {

            if (doctorId == null || date == null) {
                throw new IllegalArgumentException(
                        "Doctor Id and Date are required"
                );
            }

            DoctorEntity doctor =
                    doctorService.findDoctorById(doctorId);

            UUID hospitalId;
            if (SecurityUtils.isPatient()) {
                if (doctor.getHospital() == null) {
                    throw new IllegalArgumentException("Doctor is not assigned to any hospital");
                }
                hospitalId = doctor.getHospital().getId();
            } else {
                hospitalId = requireCurrentHospital();
                if (doctor.getHospital() == null
                        || !hospitalId.equals(doctor.getHospital().getId())) {
                    throw new AccessDeniedException(
                            "Doctor does not belong to your hospital"
                    );
                }
            }

            if (doctor.getVerificationStatus() != DoctorEntity.VerificationStatus.APPROVED
                    || doctor.getStatus() != DoctorEntity.DoctorStatus.ACTIVE) {
                throw new IllegalArgumentException(
                        "Doctor is not currently available for appointment booking");
            }

            List<AppointmentEntity> existingAppointments =
                    appointmentRepo
                            .findByDoctorIdAndAppointmentDateAndHospitalId(
                                    doctorId,
                                    date,
                                    hospitalId
                            );

            java.util.Set<LocalTime> unavailableTimes =
                    existingAppointments
                            .stream()
                            .filter(a ->
                                    a.getAppointmentStatus()
                                            != AppointmentEntity.AppointmentStatus.CANCELLED
                            )
                            .map(AppointmentEntity::getAppointmentTime)
                            .filter(java.util.Objects::nonNull)
                            .collect(java.util.stream.Collectors.toSet());
            unavailableTimes.addAll(slotHoldService.getActiveHeldTimes(doctorId, date));

            UUID departmentId = doctor.getDepartment() != null ? doctor.getDepartment().getId() : null;
            return slotGenerationService.generateBookableSlots(
                    hospitalId,
                    departmentId,
                    doctorId,
                    date,
                    unavailableTimes);

        } catch (AccessDeniedException e) {
            throw e;

        } catch (IllegalArgumentException e) {
            throw e;

        } catch (Exception e) {
            throw new RuntimeException(
                    "Unable to fetch available slots.",
                    e
            );
        }
    }

    @Override
    @Transactional(readOnly = true)
    public AppointmentEntity findAppointmentById(
            UUID appointmentId) {

        if (appointmentId == null) {
            throw new IllegalArgumentException(
                    "Appointment Id is required"
            );
        }

        UUID hospitalId =
                requireCurrentHospital();

        return appointmentRepo
                .findByIdAndHospitalId(
                        appointmentId,
                        hospitalId
                )
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Appointment not found"
                        ));
    }

    @Override
    public void save(AppointmentEntity app) {

        if (app == null) {
            throw new IllegalArgumentException(
                    "Appointment is required"
            );
        }

        UUID hospitalId =
                requireCurrentHospital();

        if (app.getHospital() == null
                || !hospitalId.equals(
                app.getHospital().getId())) {

            throw new AccessDeniedException(
                    "Cannot save appointment outside your hospital"
            );
        }

        appointmentRepo.save(app);
    }

    private UUID requireCurrentHospital() {

        UUID hospitalId =
                tenantContextService
                        .getCurrentUserHospitalId();

        if (hospitalId == null) {
            throw new AccessDeniedException(
                    "Hospital context is required"
            );
        }

        return hospitalId;
    }

    private String generateAppointmentCode(
            LocalDate date) {

        String dateStr =
                date.toString()
                        .replace("-", "");

        String rand =
                UUID.randomUUID()
                        .toString()
                        .substring(0, 5)
                        .toUpperCase();

        return "APT-" + dateStr + "-" + rand;
    }

    @Override
    public long count() {
        return appointmentRepo.count();
    }

    @Override
    public long countByAppointmentDate(
            LocalDate date) {

        return appointmentRepo
                .countByAppointmentDate(date);
    }

    @Override
    public boolean existsByDoctorIdAndPatientId(
            UUID doctorId,
            UUID patientId
    ) {
        return appointmentRepo
                .existsByDoctorIdAndPatientId(
                        doctorId,
                        patientId
                );
    }

    @Override
    public boolean existsByDoctorIdAndPatientIdAndHospitalId(
            UUID doctorId,
            UUID patientId,
            UUID hospitalId
    ) {
        return appointmentRepo
                .existsByDoctorIdAndPatientIdAndHospitalId(
                        doctorId,
                        patientId,
                        hospitalId
                );
    }

    @Override
    @Transactional(readOnly = true)
    public long countByHospitalId(UUID hospitalId) {
        return appointmentRepo.countByHospitalId(hospitalId);
    }

    @Override
    @Transactional(readOnly = true)
    public long countByAppointmentDateAndHospitalId(LocalDate date, UUID hospitalId) {
        return appointmentRepo.countByAppointmentDateAndHospitalId(date, hospitalId);
    }

    private void notifyAppointmentBooked(AppointmentEntity appointment) {
        if (appointment == null) return;
        if (appointment.getPatient() != null && appointment.getPatient().getAccount() != null) {
            String doctorName = (appointment.getDoctor() != null && appointment.getDoctor().getAccount() != null)
                    ? appointment.getDoctor().getAccount().getFirstName() + " " + appointment.getDoctor().getAccount().getLastName()
                    : "your doctor";

            notificationService.createNotification(
                    appointment.getPatient().getAccount(),
                    "Appointment Confirmed",
                    "Your appointment (" + appointment.getAppointmentNumber() + ") with Dr. "
                            + doctorName + " has been booked for " + appointment.getAppointmentDate() + " at " + appointment.getAppointmentTime() + ".",
                    NotificationType.APPOINTMENT_BOOKED
            );

            // Twilio SMS & WhatsApp Confirmation (Non-blocking, graceful fallback)
            String hospitalName = "HealthNexus Clinic";
            try {
                if (appointment.getHospital() != null && appointment.getHospital().getHospitalName() != null) {
                    hospitalName = appointment.getHospital().getHospitalName();
                }
            } catch (Exception ignored) {
                // Lazy proxy initialization failure should not break appointment booking
            }
            String patientPhone = appointment.getPatient().getAccount().getPhoneNumber();
            if (patientPhone != null && !patientPhone.isBlank() && twilioService != null) {
                String confirmationMessage = String.format(
                        "HealthNexus Confirmation: Appointment #%s with Dr. %s at %s is confirmed for %s at %s.",
                        appointment.getAppointmentNumber(), doctorName, hospitalName, appointment.getAppointmentDate(), appointment.getAppointmentTime());
                twilioService.sendSmsAsync(patientPhone, confirmationMessage);
                twilioService.sendWhatsAppAsync(patientPhone, confirmationMessage);
            }
        }
        if (appointment.getDoctor() != null && appointment.getDoctor().getAccount() != null) {
            notificationService.createNotification(
                    appointment.getDoctor().getAccount(),
                    "New Appointment",
                    "You have a new appointment (" + appointment.getAppointmentNumber() + ") scheduled for "
                            + appointment.getAppointmentDate() + " at " + appointment.getAppointmentTime() + ".",
                    NotificationType.APPOINTMENT_BOOKED
            );
        }
        if (appointment.getHospital() != null && receptionistRepo != null) {
            List<ReceptionistEntity> receptionists = receptionistRepo.findByHospitalId(appointment.getHospital().getId());
            for (ReceptionistEntity rec : receptionists) {
                if (rec.getAccount() != null) {
                    notificationService.createNotification(
                            rec.getAccount(),
                            "New Appointment",
                            "A patient appointment (" + appointment.getAppointmentNumber() + ") has been added to today's schedule for "
                                     + appointment.getAppointmentDate() + " at " + appointment.getAppointmentTime() + ".",
                            NotificationType.APPOINTMENT_BOOKED
                    );
                }
            }
        }
    }

    private void notifyAppointmentUpdated(AppointmentEntity appointment) {
        if (appointment == null) return;
        if (appointment.getPatient() != null && appointment.getPatient().getAccount() != null) {
            notificationService.createNotification(
                    appointment.getPatient().getAccount(),
                    "Appointment Updated",
                    "Your appointment (" + appointment.getAppointmentNumber() + ") has been updated to "
                            + appointment.getAppointmentDate() + " at " + appointment.getAppointmentTime() + ".",
                    NotificationType.APPOINTMENT_UPDATED
            );

            // Twilio SMS Alert (Non-blocking)
            String patientPhone = appointment.getPatient().getAccount().getPhoneNumber();
            if (patientPhone != null && !patientPhone.isBlank() && twilioService != null) {
                String smsBody = String.format("HealthNexus: Appointment #%s updated to %s at %s.",
                        appointment.getAppointmentNumber(), appointment.getAppointmentDate(), appointment.getAppointmentTime());
                twilioService.sendSmsAsync(patientPhone, smsBody);
            }
        }
        if (appointment.getDoctor() != null && appointment.getDoctor().getAccount() != null) {
            notificationService.createNotification(
                    appointment.getDoctor().getAccount(),
                    "Appointment Updated",
                    "Appointment (" + appointment.getAppointmentNumber() + ") for Patient "
                            + (appointment.getPatient() != null && appointment.getPatient().getAccount() != null ? appointment.getPatient().getAccount().getFirstName() + " " + appointment.getPatient().getAccount().getLastName() : "")
                            + " has been updated to " + appointment.getAppointmentDate() + " at " + appointment.getAppointmentTime() + ".",
                    NotificationType.APPOINTMENT_UPDATED
            );
        }
        if (appointment.getHospital() != null && receptionistRepo != null) {
            List<ReceptionistEntity> receptionists = receptionistRepo.findByHospitalId(appointment.getHospital().getId());
            for (ReceptionistEntity rec : receptionists) {
                if (rec.getAccount() != null) {
                    notificationService.createNotification(
                            rec.getAccount(),
                            "Appointment Updated",
                            "Appointment (" + appointment.getAppointmentNumber() + ") schedule updated to "
                                    + appointment.getAppointmentDate() + " at " + appointment.getAppointmentTime() + ".",
                            NotificationType.APPOINTMENT_UPDATED
                    );
                }
            }
        }
    }

    private void notifyAppointmentCancelled(AppointmentEntity appointment) {
        if (appointment == null) return;
        if (appointment.getPatient() != null && appointment.getPatient().getAccount() != null) {
            notificationService.createNotification(
                    appointment.getPatient().getAccount(),
                    "Appointment Cancelled",
                    "Your appointment (" + appointment.getAppointmentNumber() + ") scheduled for "
                            + appointment.getAppointmentDate() + " at " + appointment.getAppointmentTime() + " has been cancelled.",
                    NotificationType.APPOINTMENT_CANCELLED
            );

            // Twilio SMS Alert (Non-blocking)
            String patientPhone = appointment.getPatient().getAccount().getPhoneNumber();
            if (patientPhone != null && !patientPhone.isBlank() && twilioService != null) {
                String smsBody = String.format("HealthNexus: Appointment #%s scheduled for %s has been cancelled.",
                        appointment.getAppointmentNumber(), appointment.getAppointmentDate());
                twilioService.sendSmsAsync(patientPhone, smsBody);
            }
        }
        if (appointment.getDoctor() != null && appointment.getDoctor().getAccount() != null) {
            notificationService.createNotification(
                    appointment.getDoctor().getAccount(),
                    "Appointment Cancelled",
                    "Appointment (" + appointment.getAppointmentNumber() + ") for Patient "
                            + (appointment.getPatient() != null && appointment.getPatient().getAccount() != null ? appointment.getPatient().getAccount().getFirstName() + " " + appointment.getPatient().getAccount().getLastName() : "")
                            + " on " + appointment.getAppointmentDate() + " has been cancelled.",
                    NotificationType.APPOINTMENT_CANCELLED
            );
        }
        if (appointment.getHospital() != null && receptionistRepo != null) {
            List<ReceptionistEntity> receptionists = receptionistRepo.findByHospitalId(appointment.getHospital().getId());
            for (ReceptionistEntity rec : receptionists) {
                if (rec.getAccount() != null) {
                    notificationService.createNotification(
                            rec.getAccount(),
                            "Appointment Cancelled",
                            "Appointment (" + appointment.getAppointmentNumber() + ") on "
                                    + appointment.getAppointmentDate() + " has been cancelled.",
                            NotificationType.APPOINTMENT_CANCELLED
                    );
                }
            }
        }
    }
}
