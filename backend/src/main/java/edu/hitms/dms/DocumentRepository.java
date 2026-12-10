package edu.hitms.dms;

import java.util.Optional;
import java.util.UUID;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

interface DocumentRepository extends JpaRepository<Document, UUID> {
    Optional<Document> findByIdAndDeletedFalse(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Document> findLockedByIdAndDeletedFalse(UUID id);
}
