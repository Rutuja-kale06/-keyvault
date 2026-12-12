package io.keyvault.audit;

import io.keyvault.token.TokenService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

@Service
public class AuditService {

    public static final String GENESIS = "0".repeat(64);

    private final AuditEventRepository repository;
    private final TransactionTemplate txTemplate;
    private final Object writeLock = new Object();

    public AuditService(AuditEventRepository repository, PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.txTemplate = new TransactionTemplate(transactionManager);
        // Audit writes commit independently of the business transaction so that a rollback
        // cannot erase evidence of an attempted action.
        this.txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public AuditEvent record(UUID actorId, String actorEmail, String actionType,
                             String targetType, String targetId, String metadata, String ip) {
        synchronized (writeLock) {
            return txTemplate.execute(status -> insert(actorId, actorEmail, actionType, targetType,
                    targetId, metadata, ip));
        }
    }

    private AuditEvent insert(UUID actorId, String actorEmail, String actionType,
                              String targetType, String targetId, String metadata, String ip) {
        AuditEvent previous = repository.findTopByOrderBySeqDesc().orElse(null);
        AuditEvent event = new AuditEvent();
        event.setSeq(previous == null ? 1L : previous.getSeq() + 1);
        event.setActorId(actorId);
        event.setActorEmail(actorEmail);
        event.setActionType(trim(actionType, 64));
        event.setTargetType(trim(targetType, 48));
        event.setTargetId(trim(targetId, 80));
        event.setMetadata(trim(metadata, 2000));
        event.setIp(trim(ip, 64));
        event.setPrevHash(previous == null ? GENESIS : previous.getHash());
        event.setCreatedAt(Instant.now().truncatedTo(ChronoUnit.MILLIS));
        event.setHash(sha256(canonical(event)));
        return repository.saveAndFlush(event);
    }

    /**
     * Recomputes the full chain. Returns the first broken record, if any.
     */
    public ChainVerification verifyChain() {
        List<AuditEvent> events = repository.findAllByOrderBySeqAsc();
        String expectedPrev = GENESIS;
        long expectedSeq = 1;
        for (AuditEvent event : events) {
            if (event.getSeq() != expectedSeq) {
                return ChainVerification.broken(event.getSeq(), "Sequence gap at record " + event.getSeq());
            }
            if (!expectedPrev.equals(event.getPrevHash())) {
                return ChainVerification.broken(event.getSeq(), "Previous-hash mismatch at record " + event.getSeq());
            }
            if (!sha256(canonical(event)).equals(event.getHash())) {
                return ChainVerification.broken(event.getSeq(), "Content hash mismatch at record " + event.getSeq());
            }
            expectedPrev = event.getHash();
            expectedSeq++;
        }
        return new ChainVerification(true, events.size(), expectedPrev, null);
    }

    static String canonical(AuditEvent event) {
        return String.join("|",
                String.valueOf(event.getSeq()),
                String.valueOf(event.getId()),
                String.valueOf(event.getActorId()),
                nullSafe(event.getActorEmail()),
                nullSafe(event.getActionType()),
                nullSafe(event.getTargetType()),
                nullSafe(event.getTargetId()),
                nullSafe(event.getMetadata()),
                nullSafe(event.getIp()),
                String.valueOf(event.getCreatedAt().toEpochMilli()),
                event.getPrevHash());
    }

    private static String sha256(String value) {
        return TokenService.sha256(value);
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private static String trim(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    public record ChainVerification(boolean valid, long records, String headHash, String message) {
        static ChainVerification broken(long seq, String message) {
            return new ChainVerification(false, seq, null, message);
        }
    }

    public static String canonicalForTest(AuditEvent event) {
        return canonical(event);
    }

    public static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
