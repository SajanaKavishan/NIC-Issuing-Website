package com.project.nic.service;

import com.project.nic.model.NewNicForm;
import com.project.nic.repository.NewNicFormRepository;
import com.project.nic.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Optional;
import java.util.Set;

@Service
public class NewNicFormService {
    private static final Set<String> ALLOWED_STATUSES = Set.of("PENDING", "PROCESSING", "APPROVED", "REJECTED", "DELIVERED");
    private static final Set<String> ACTIVE_STATUSES = Set.of("PENDING", "PROCESSING");
    private static final String ACTIVE_APPLICATION_MESSAGE = "You already have an active NIC application being processed.";

    private final NewNicFormRepository repository;
    private final UserRepository userRepository;
    private final NotificationService notificationService;

    public NewNicFormService(NewNicFormRepository repository, UserRepository userRepository, NotificationService notificationService) {
        this.repository = repository;
        this.userRepository = userRepository;
        this.notificationService = notificationService;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public NewNicForm save(NewNicForm form) {
        boolean isNew = form.getId() == null;
        if (isNew) {
            Long userId = form.getUserId();
            if (userId == null || userRepository.findByIdForUpdate(userId).isEmpty()) {
                throw new IllegalArgumentException("A valid user is required to submit a New NIC application.");
            }
            ensureNoActiveApplication(userId);
        }
        if (form.getStatus() == null || form.getStatus().isBlank()) {
            form.setStatus("PENDING");
        }
        NewNicForm saved = repository.save(form);
        if (isNew) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    notificationService.applicationSubmitted("new", saved.getId(), saved.getUserEmail(), saved.getContactNumber());
                }
            });
        }
        return saved;
    }

    public List<NewNicForm> findAll() {
        return repository.findAll();
    }

    public List<NewNicForm> findByUserId(Long userId) {
        return repository.findByUserId(userId);
    }

    public void ensureNoActiveApplication(Long userId) {
        if (userId != null && repository.existsByUserIdAndStatusIn(userId, ACTIVE_STATUSES)) {
            throw new IllegalArgumentException(ACTIVE_APPLICATION_MESSAGE);
        }
    }

    public Optional<NewNicForm> findById(Long id) {
        return repository.findById(id);
    }

    public NewNicForm updateStatus(Long id, String status) {
        String normalizedStatus = normalizeStatus(status);
        return repository.findById(id).map(existing -> {
            String previousStatus = existing.getStatus();
            existing.setStatus(normalizedStatus);
            NewNicForm saved = repository.save(existing);
            if (!normalizedStatus.equalsIgnoreCase(previousStatus == null ? "" : previousStatus)) {
                notificationService.applicationStatusChanged("new", saved.getId(), saved.getStatus(), saved.getUserEmail(), saved.getContactNumber());
            }
            return saved;
        }).orElseThrow(() -> new IllegalArgumentException("New NIC application with id " + id + " not found"));
    }

    private String normalizeStatus(String status) {
        String normalizedStatus = status == null ? "PENDING" : status.trim().toUpperCase().replaceAll("\\s+", "_");
        if (!ALLOWED_STATUSES.contains(normalizedStatus)) {
            throw new IllegalArgumentException("Invalid status: " + status);
        }
        return normalizedStatus;
    }
}
