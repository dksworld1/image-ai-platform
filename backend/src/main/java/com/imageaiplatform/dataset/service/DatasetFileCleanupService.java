package com.imageaiplatform.dataset.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Service
public class DatasetFileCleanupService {
    private static final Logger log = LoggerFactory.getLogger(DatasetFileCleanupService.class);

    record FileCreated(Path path) {}

    @TransactionalEventListener(phase = TransactionPhase.AFTER_ROLLBACK)
    public void removeRolledBackFile(FileCreated file) {
        try {
            Files.deleteIfExists(file.path());
        } catch (IOException failure) {
            log.warn("Could not remove rolled-back file {}", file.path(), failure);
        }
    }
}
