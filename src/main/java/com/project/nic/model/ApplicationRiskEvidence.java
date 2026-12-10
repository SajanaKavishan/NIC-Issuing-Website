package com.project.nic.model;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PrePersist;

import java.time.Instant;

@MappedSuperclass
public abstract class ApplicationRiskEvidence {
    @Column(updatable = false)
    private Instant submittedAt;
    private Boolean photoValid;
    private Double ocrConfidence;

    @PrePersist
    private void recordSubmissionTime() {
        if (submittedAt == null) submittedAt = Instant.now();
    }

    public Instant getSubmittedAt() {
        return submittedAt;
    }

    public Boolean getPhotoValid() {
        return photoValid;
    }

    public Double getOcrConfidence() {
        return ocrConfidence;
    }

    public void recordDocumentChecks(Boolean photoValid, Double ocrConfidence) {
        this.photoValid = photoValid;
        this.ocrConfidence = ocrConfidence;
    }
}
