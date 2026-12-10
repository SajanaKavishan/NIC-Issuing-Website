package com.project.nic.service;

import com.project.nic.model.ApplicationRiskEvidence;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;

@Service
public class AiApplicationEvidence {
    private static final int MAX_CHECKS = 2048;
    private static final Duration LIFETIME = Duration.ofMinutes(30);
    private final LinkedHashMap<Key, Check> checks = new LinkedHashMap<>();

    public void rememberPhoto(Long userId, MultipartFile file, boolean valid) {
        remember(key(userId, file, Kind.PHOTO), valid ? 1 : 0);
    }

    public void rememberOcr(Long userId, MultipartFile file, double confidence) {
        if (confidence >= 0 && confidence <= 1) {
            remember(key(userId, file, Kind.OCR), confidence);
        }
    }

    public void attach(ApplicationRiskEvidence application, Long userId, MultipartFile certificate, MultipartFile photo) {
        Double photoResult = lookup(key(userId, photo, Kind.PHOTO));
        Double ocrResult = lookup(key(userId, certificate, Kind.OCR));
        application.recordDocumentChecks(photoResult == null ? null : photoResult == 1, ocrResult);
    }

    private synchronized void remember(Key key, double result) {
        if (key == null) return;
        Instant now = Instant.now();
        checks.values().removeIf(check -> !check.expiresAt().isAfter(now));
        checks.remove(key);
        if (checks.size() >= MAX_CHECKS) checks.remove(checks.keySet().iterator().next());
        checks.put(key, new Check(result, now.plus(LIFETIME)));
    }

    private synchronized Double lookup(Key key) {
        Check check = checks.get(key);
        return check != null && check.expiresAt().isAfter(Instant.now()) ? check.result() : null;
    }

    private Key key(Long userId, MultipartFile file, Kind kind) {
        if (userId == null || file == null || file.isEmpty()) return null;
        try (var input = new DigestInputStream(file.getInputStream(), MessageDigest.getInstance("SHA-256"))) {
            input.transferTo(OutputStream.nullOutputStream());
            return new Key(userId, HexFormat.of().formatHex(input.getMessageDigest().digest()), kind);
        } catch (IOException ex) {
            return null;
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private enum Kind { PHOTO, OCR }
    private record Key(Long userId, String digest, Kind kind) {}
    private record Check(double result, Instant expiresAt) {}
}
