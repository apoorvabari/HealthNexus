package org.proj.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Pattern;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.proj.entity.ReceptionistEntity.Shift;
import org.proj.entity.ReceptionistEntity.ReceptionistStatus;

import java.time.LocalDate;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReceptionistRequest {

    private UUID accountId;

    private UUID hospitalId;

    @Size(min = 3, max = 20, message = "Employee code must be between 3 and 20 characters")
    @Pattern(regexp = "^[A-Za-z0-9\\-_]+$", message = "Employee code must contain only alphanumeric characters, hyphens, or underscores")
    private String employeeCode;

    private Shift shift;

    @PastOrPresent(message = "Joining date must be in the past or present")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate joiningDate;

    @Builder.Default
    private ReceptionistStatus status = ReceptionistStatus.ACTIVE;

    private String firstName;

    private String middleName;

    private String lastName;

    @Email(message = "Invalid email format")
    private String email;

    @Pattern(regexp = "^[0-9]{10}$", message = "Phone number must be exactly 10 digits")
    private String phoneNumber;
}
