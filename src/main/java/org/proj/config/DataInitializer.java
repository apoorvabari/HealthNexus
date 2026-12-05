package org.proj.config;

import org.proj.entity.DoctorEntity;
import org.proj.entity.RoleEntity;
import org.proj.entity.UserEntity;
import org.proj.repository.DoctorRepo;
import org.proj.repository.RoleRepo;
import org.proj.repository.UserRepo;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
public class DataInitializer {

    @Bean
    public CommandLineRunner initRoles(RoleRepo roleRepo, UserRepo userRepo, DoctorRepo doctorRepo) {
        return args -> {
            List<String> roles = List.of("admin", "patient", "doctor", "receptionist");
            for (String roleName : roles) {
                if (roleRepo.findByRoleName(roleName).isEmpty()) {
                    RoleEntity role = RoleEntity.builder()
                            .roleName(roleName)
                            .isActive(true)
                            .build();
                    roleRepo.save(role);
                }
            }

            // Backfill preliminary DoctorEntity records for any legacy doctor user accounts
            // that registered before preliminary doctor creation was introduced.
            for (UserEntity user : userRepo.findAll()) {
                if (user == null || user.getId() == null || user.getRole() == null || user.getRole().getRoleName() == null) {
                    continue;
                }
                if (Boolean.TRUE.equals(user.getIsDeleted())) {
                    continue;
                }
                String roleName = user.getRole().getRoleName().trim();
                // Legacy migration: existing patients who already logged in previously remain email-verified
                if (("patient".equalsIgnoreCase(roleName) || "ROLE_PATIENT".equalsIgnoreCase(roleName))
                        && user.getLastLogin() != null
                        && !Boolean.TRUE.equals(user.getIsEmailVerified())) {
                    user.setIsEmailVerified(true);
                    userRepo.save(user);
                }
                if ("doctor".equalsIgnoreCase(roleName) || "ROLE_DOCTOR".equalsIgnoreCase(roleName)) {
                    if (!doctorRepo.existsByAccountId(user.getId())) {
                        DoctorEntity preliminary = DoctorEntity.builder()
                                .account(user)
                                .status(DoctorEntity.DoctorStatus.INACTIVE)
                                .verificationStatus(DoctorEntity.VerificationStatus.PENDING)
                                .profileCompleted(false)
                                .build();
                        doctorRepo.save(preliminary);
                    }
                }
            }
        };
    }

}
