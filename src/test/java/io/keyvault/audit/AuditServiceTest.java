package io.keyvault.audit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuditServiceTest {

    private AuditService auditService;
    private List<AuditEvent> events;

    @BeforeEach
    void setUp() {
        AuditEventRepository repository = mock(AuditEventRepository.class);
        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any(TransactionDefinition.class)))
                .thenReturn(mock(TransactionStatus.class));

        events = new ArrayList<>();
        when(repository.saveAndFlush(any(AuditEvent.class))).thenAnswer(invocation -> {
            AuditEvent event = invocation.getArgument(0);
            events.add(event);
            return event;
        });
        when(repository.findTopByOrderBySeqDesc()).thenAnswer(invocation -> events.isEmpty()
                ? Optional.empty() : Optional.of(events.get(events.size() - 1)));
        when(repository.findAllByOrderBySeqAsc()).thenReturn(events);

        auditService = new AuditService(repository, transactionManager);
    }

    @Test
    void chainsRecordsWithSequenceAndPreviousHash() {
        auditService.record(UUID.randomUUID(), "admin@keyvault.io", "TOKEN_CREATED", "VIRTUAL_TOKEN",
                "abc", "prefix=kv_live_1234", "10.0.0.1");
        auditService.record(UUID.randomUUID(), "admin@keyvault.io", "TOKEN_REVOKED", "VIRTUAL_TOKEN",
                "abc", "reason=lost laptop", "10.0.0.1");
        auditService.record(UUID.randomUUID(), "system", "ANOMALY_DETECTED", "VIRTUAL_TOKEN",
                "abc", "observed=400", null);

        assertEquals(3, events.size());
        assertEquals(1L, events.get(0).getSeq());
        assertEquals(AuditService.GENESIS, events.get(0).getPrevHash());
        assertEquals(events.get(0).getHash(), events.get(1).getPrevHash());
        assertEquals(events.get(1).getHash(), events.get(2).getPrevHash());

        AuditService.ChainVerification verification = auditService.verifyChain();
        assertTrue(verification.valid());
        assertEquals(3, verification.records());
    }

    @Test
    void detectsTamperedContent() {
        auditService.record(null, "admin@keyvault.io", "EMPLOYEE_CREATED", "USER", "u1", "code=EMP001", null);
        auditService.record(null, "admin@keyvault.io", "EMPLOYEE_CREATED", "USER", "u2", "code=EMP002", null);

        events.get(0).setMetadata("code=EMP999");

        AuditService.ChainVerification verification = auditService.verifyChain();
        assertFalse(verification.valid());
        assertEquals(1, verification.records());
        assertTrue(verification.message().contains("Content hash"));
    }

    @Test
    void detectsDeletedOrReorderedRecords() {
        auditService.record(null, "system", "A", "T", "1", null, null);
        auditService.record(null, "system", "B", "T", "2", null, null);
        auditService.record(null, "system", "C", "T", "3", null, null);

        events.remove(1);

        AuditService.ChainVerification verification = auditService.verifyChain();
        assertFalse(verification.valid());
        assertTrue(verification.message().contains("Sequence gap"));
    }
}
