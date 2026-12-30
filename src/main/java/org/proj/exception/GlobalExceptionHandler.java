package org.proj.exception;

import jakarta.persistence.EntityNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import jakarta.persistence.OptimisticLockException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.HashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger logger =
            LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleAccessDeniedException(
            AccessDeniedException ex) {

        logger.warn("Access denied: {}", ex.getMessage());

        Map<String, Object> response = new HashMap<>();
        response.put("message", ex.getMessage() != null && !ex.getMessage().isBlank() ? ex.getMessage() : "Access denied");

        return ResponseEntity
                .status(HttpStatus.FORBIDDEN)
                .body(response);
    }

    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<Map<String, Object>> handleBadCredentialsException(
            BadCredentialsException ex) {

        Map<String, Object> response = new HashMap<>();
        response.put("message", ex.getMessage() != null && !ex.getMessage().isBlank()
                ? ex.getMessage()
                : "Invalid email or password.");

        return ResponseEntity
                .status(HttpStatus.UNAUTHORIZED)
                .body(response);
    }

    @ExceptionHandler(DisabledException.class)
    public ResponseEntity<Map<String, Object>> handleDisabledException(
            DisabledException ex) {

        Map<String, Object> response = new HashMap<>();
        response.put("message", ex.getMessage() != null && !ex.getMessage().isBlank()
                ? ex.getMessage()
                : "Account is disabled or email is not verified.");

        return ResponseEntity
                .status(HttpStatus.FORBIDDEN)
                .body(response);
    }

    @ExceptionHandler(LockedException.class)
    public ResponseEntity<Map<String, Object>> handleLockedException(
            LockedException ex) {

        Map<String, Object> response = new HashMap<>();
        response.put("message", ex.getMessage() != null && !ex.getMessage().isBlank()
                ? ex.getMessage()
                : "Account is temporarily locked due to too many failed attempts.");

        return ResponseEntity
                .status(HttpStatus.LOCKED)
                .body(response);
    }

    @ExceptionHandler(TooManyRequestsException.class)
    public ResponseEntity<Map<String, Object>> handleTooManyRequestsException(
            TooManyRequestsException ex) {

        Map<String, Object> response = new HashMap<>();
        response.put("message", ex.getMessage() != null && !ex.getMessage().isBlank()
                ? ex.getMessage()
                : "Too many requests. Please slow down and try again shortly.");

        return ResponseEntity
                .status(HttpStatus.TOO_MANY_REQUESTS)
                .body(response);
    }

    @ExceptionHandler({ ObjectOptimisticLockingFailureException.class, OptimisticLockException.class })
    public ResponseEntity<Map<String, Object>> handleOptimisticLockingFailure(Exception ex) {
        logger.warn("Optimistic locking conflict: {}", ex.getMessage());

        Map<String, Object> response = new HashMap<>();
        response.put("message", "This record was modified by another request. Please refresh and try again.");

        return ResponseEntity
                .status(HttpStatus.CONFLICT)
                .body(response);
    }

    @ExceptionHandler(SlotConflictException.class)
    public ResponseEntity<Map<String, Object>> handleSlotConflict(SlotConflictException ex) {
        logger.warn("Slot conflict: {}", ex.getMessage());

        Map<String, Object> response = new HashMap<>();
        response.put("message", ex.getMessage() != null && !ex.getMessage().isBlank()
                ? ex.getMessage()
                : "The requested time slot is already booked or held.");

        return ResponseEntity
                .status(HttpStatus.CONFLICT)
                .body(response);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, Object>> handleDataIntegrityViolationException(
            DataIntegrityViolationException ex) {

        Throwable root = ex.getMostSpecificCause();
        String raw = root != null && root.getMessage() != null
                ? root.getMessage().toLowerCase()
                : "";

        logger.warn("Data integrity violation: {}", root != null ? root.getMessage() : ex.getMessage());

        String message;
        if (raw.contains("duplicate entry")) {
            if (raw.contains("slot") || raw.contains("appointment")) {
                message = "The requested time slot is already booked. Please choose another slot.";
            } else if (raw.contains("email")) {
                message = "An account with this email already exists.";
            } else if (raw.contains("license")) {
                message = "A doctor with this license number already exists.";
            } else if (raw.contains("employee")) {
                message = "An employee with this code already exists in this hospital.";
            } else {
                message = "A record with the same unique value already exists.";
            }
        } else if (raw.contains("cannot be null")) {
            message = "A required field is missing.";
        } else if (raw.contains("foreign key constraint")) {
            message = "The referenced record does not exist or cannot be modified because it is in use.";
        } else if (raw.contains("data too long")) {
            message = "One of the provided values exceeds the maximum allowed length.";
        } else {
            message = "The request could not be completed due to a database constraint conflict.";
        }

        Map<String, Object> response = new HashMap<>();
        response.put("message", message);

        return ResponseEntity
                .status(HttpStatus.CONFLICT)
                .body(response);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidationException(
            MethodArgumentNotValidException ex) {

        Map<String, Object> response = new HashMap<>();
        Map<String, String> errors = new HashMap<>();

        ex.getBindingResult()
                .getAllErrors()
                .forEach(error -> {

                    if (error instanceof FieldError fieldError) {
                        errors.put(
                                fieldError.getField(),
                                fieldError.getDefaultMessage()
                        );
                    } else {
                        errors.put(
                                error.getObjectName(),
                                error.getDefaultMessage()
                        );
                    }
                });

        response.put("message", "Validation failed");
        response.put("errors", errors);

        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(response);
    }

    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleEntityNotFoundException(
            EntityNotFoundException ex) {

        logger.debug("Resource not found: {}", ex.getMessage());

        Map<String, Object> response = new HashMap<>();
        response.put("message", "Resource not found");

        return ResponseEntity
                .status(HttpStatus.NOT_FOUND)
                .body(response);
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleResourceNotFoundException(
            ResourceNotFoundException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("message", ex.getMessage() != null && !ex.getMessage().isBlank() ? ex.getMessage() : "Resource not found");
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);
    }

    @ExceptionHandler(BadRequestException.class)
    public ResponseEntity<Map<String, Object>> handleBadRequestException(
            BadRequestException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("message", ex.getMessage() != null && !ex.getMessage().isBlank() ? ex.getMessage() : "Invalid request");
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleHttpMessageNotReadableException(
            HttpMessageNotReadableException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("message", "Malformed JSON request body");
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> handleMethodArgumentTypeMismatchException(
            MethodArgumentTypeMismatchException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("message", "Invalid parameter value for '" + ex.getName() + "'");
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNoResourceFoundException(
            NoResourceFoundException ex) {
        Map<String, Object> response = new HashMap<>();
        response.put("message", "Endpoint not found");
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalArgumentException(
            IllegalArgumentException ex) {

        String message = ex.getMessage();

        HttpStatus status = HttpStatus.BAD_REQUEST;

        /*
         * Preserve the existing API behavior for common application
         * validation cases without exposing arbitrary exception
         * messages from unexpected code paths.
         */
        if (message != null) {

            String normalized =
                    message.toLowerCase();

            if (normalized.contains("already exists")
                    || normalized.contains("already exist")
                    || normalized.contains("duplicate")) {

                status = HttpStatus.CONFLICT;

            } else if (normalized.contains("not found")) {

                status = HttpStatus.NOT_FOUND;
            }
        }

        Map<String, Object> response = new HashMap<>();

        /*
         * IllegalArgumentException is normally generated by explicit
         * application validation, so its message is retained here.
         */
        response.put(
                "message",
                message != null
                        ? message
                        : "Invalid request"
        );

        return ResponseEntity
                .status(status)
                .body(response);
    }

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<Map<String, Object>> handleRuntimeException(
            RuntimeException ex) {

        /*
         * Never send the exception message/stack trace to the client.
         * It may contain SQL, database information, class names,
         * filesystem paths, or other internal implementation details.
         */
        logger.error(
                "Unhandled application exception",
                ex
        );

        Map<String, Object> response = new HashMap<>();
        response.put(
                "message",
                "An internal server error occurred"
        );

        return ResponseEntity
                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(response);
    }

    @ExceptionHandler(DoctorLocationConflictException.class)
    public ResponseEntity<org.proj.dto.DoctorLocationConflictResponse> handleDoctorLocationConflict(
            DoctorLocationConflictException ex) {
        logger.warn("Doctor duty location conflict: {}", ex.getMessage());
        return ResponseEntity
                .status(HttpStatus.CONFLICT)
                .body(ex.getConflictData());
    }


    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleException(
            Exception ex) {

        logger.error(
                "Unhandled exception",
                ex
        );

        Map<String, Object> response = new HashMap<>();
        response.put(
                "message",
                "An internal server error occurred"
        );

        return ResponseEntity
                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(response);
    }
}