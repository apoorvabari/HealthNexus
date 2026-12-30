package org.proj.dto;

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
public class ReceptionistResponse {
    private UUID id;
    private UUID accountId;
    private String accountName;
    private String firstName;
    private String middleName;
    private String lastName;
    private String email;
    private String phoneNumber;
    private UUID hospitalId;
    private String hospitalName;
    private String employeeCode;
    private Shift shift;
    private LocalDate joiningDate;
    private ReceptionistStatus status;
    private String message;
}
