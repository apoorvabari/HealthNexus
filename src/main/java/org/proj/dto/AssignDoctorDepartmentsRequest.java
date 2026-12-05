package org.proj.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AssignDoctorDepartmentsRequest {

    @NotNull(message = "Hospital ID is required")
    private UUID hospitalId;

    @NotEmpty(message = "At least one department ID is required")
    private List<UUID> departmentIds;
}
