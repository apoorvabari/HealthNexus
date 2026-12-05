package org.proj.service;

import org.proj.entity.DoctorEntity;
import org.proj.entity.UserEntity;
import org.proj.repository.DoctorRepo;
import org.proj.repository.UserRepo;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service("securityService")
public class SecurityService {

    @Autowired
    private UserRepo userRepository;

    @Autowired(required = false)
    private DoctorRepo doctorRepository;

    /**
     * Ensures a DOCTOR principal is verified (APPROVED) and ACTIVE before performing clinical actions.
     */
    public boolean isApprovedDoctor(Authentication authentication) {
        if (authentication == null || doctorRepository == null) {
            return false;
        }
        UUID accountId = null;
        if (authentication.getPrincipal() instanceof UserEntity user) {
            accountId = user.getId();
        } else if (authentication.getPrincipal() instanceof UserDetails userDetails) {
            String email = userDetails.getUsername();
            if (email != null && !email.isBlank()) {
                accountId = userRepository.findByEmail(email.trim().toLowerCase())
                        .map(UserEntity::getId)
                        .orElse(null);
            }
        }
        if (accountId == null) {
            return false;
        }
        return doctorRepository.findByAccountId(accountId)
                .map(doc -> doc.getVerificationStatus() == DoctorEntity.VerificationStatus.APPROVED
                        && doc.getStatus() == DoctorEntity.DoctorStatus.ACTIVE)
                .orElse(false);
    }

    public boolean isOwner(Authentication authentication, UUID requestedId) {
        if (authentication == null || requestedId == null) {
            return false;
        }

        if (authentication.getPrincipal() instanceof UserEntity) {
            UserEntity user = (UserEntity) authentication.getPrincipal();
            return requestedId.equals(user.getId());
        }

        if (authentication.getPrincipal() instanceof UserDetails) {
            UserDetails userDetails = (UserDetails) authentication.getPrincipal();
            String email = userDetails.getUsername();
            if (email == null || email.isBlank()) {
                return false;
            }
            return userRepository.findById(requestedId)
                    .map(u -> u.getEmail().equalsIgnoreCase(email.trim()))
                    .orElse(false);
        }

        return false;
    }
}
