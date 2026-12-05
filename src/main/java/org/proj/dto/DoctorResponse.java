package org.proj.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.proj.entity.DoctorEntity.DoctorStatus;
import org.proj.entity.DoctorEntity.VerificationStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DoctorResponse {
    private UUID id;

    private UUID accountId;
    private String accountName;
    private String accountEmail;

    private UUID hospitalId;
    private String hospitalName;
    private Double hospitalLatitude;
    private Double hospitalLongitude;
    private Double distanceKm;

    private UUID departmentId;
    private String departmentName;

    private String specialization;
    private String qualification;
    private Integer experience;
    private BigDecimal consultationFee;
    private String licenseNumber;

    private DoctorStatus status;

    private VerificationStatus verificationStatus;

    private Boolean licenseVerified;
    private Boolean degreeVerified;
    private Boolean specializationVerified;

    private String verificationRemarks;

    private UUID verifiedBy;
    private LocalDateTime verifiedAt;

    private Boolean profileCompleted;
    private String onboardingStatus;
    private LocalDateTime createdAt;
    private List<AssignedDepartmentDto> assignedDepartments;

    /** True when the doctor's login account has been blocked by an admin. */
    private Boolean accountBlocked;

    private String message;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class AssignedDepartmentDto {
        private UUID id;
        private String departmentName;
        private UUID hospitalId;
        private String hospitalName;
    }

    public java.util.Map<String, Object> getUser() {
        String fName = "";
        String lName = "";
        if (accountName != null && !accountName.isBlank()) {
            String[] parts = accountName.trim().split("\\s+", 2);
            fName = parts[0];
            lName = parts.length > 1 ? parts[1] : "";
        }
        return java.util.Map.of(
                "id", accountId != null ? accountId.toString() : "",
                "firstName", fName,
                "lastName", lName,
                "fullName", accountName != null ? accountName : "Doctor",
                "email", accountEmail != null ? accountEmail : ""
        );
    }
}
