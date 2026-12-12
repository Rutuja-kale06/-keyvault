package io.keyvault.audit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/admin/audit")
public class AuditController {

    private final AuditEventRepository repository;
    private final AuditService auditService;

    public AuditController(AuditEventRepository repository, AuditService auditService) {
        this.repository = repository;
        this.auditService = auditService;
    }

    @GetMapping
    public AuditPage events(@RequestParam(defaultValue = "0") int page,
                            @RequestParam(defaultValue = "25") int size,
                            @RequestParam(required = false) String action) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 200);
        Page<AuditEvent> result = action == null || action.isBlank()
                ? repository.findAllByOrderBySeqDesc(PageRequest.of(safePage, safeSize))
                : new org.springframework.data.domain.PageImpl<>(
                        repository.findAllByActionTypeOrderBySeqDesc(action.trim().toUpperCase()).stream()
                                .skip((long) safePage * safeSize).limit(safeSize).toList(),
                        PageRequest.of(safePage, safeSize),
                        repository.findAllByActionTypeOrderBySeqDesc(action.trim().toUpperCase()).size());
        List<EventView> items = result.getContent().stream().map(EventView::from).toList();
        return new AuditPage(items, result.getTotalElements(), safePage, safeSize);
    }

    @GetMapping("/verify")
    public VerificationView verify() {
        AuditService.ChainVerification verification = auditService.verifyChain();
        AuditEvent head = repository.findTopByOrderBySeqDesc().orElse(null);
        return new VerificationView(verification.valid(), verification.records(), verification.message(),
                head == null ? null : head.getHash(), Instant.now());
    }

    @GetMapping("/export")
    public ResponseEntity<String> export() {
        List<AuditEvent> events = repository.findAllByOrderBySeqAsc();
        String csv = "seq,created_at,actor,action,target_type,target_id,ip,prev_hash,hash\n"
                + events.stream().map(e -> String.join(",",
                        String.valueOf(e.getSeq()),
                        e.getCreatedAt().toString(),
                        csvSafe(e.getActorEmail()),
                        csvSafe(e.getActionType()),
                        csvSafe(e.getTargetType()),
                        csvSafe(e.getTargetId()),
                        csvSafe(e.getIp()),
                        e.getPrevHash(),
                        e.getHash())).collect(Collectors.joining("\n"));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"keyvault-audit.csv\"")
                .contentType(MediaType.parseMediaType("text/csv"))
                .body(csv);
    }

    private static String csvSafe(String value) {
        if (value == null) {
            return "";
        }
        String escaped = value.replace("\"", "\"\"");
        return escaped.contains(",") || escaped.contains("\n") || escaped.contains("|")
                ? "\"" + escaped + "\"" : escaped;
    }

    public record EventView(Long seq, String id, String actorEmail, String actionType,
                            String targetType, String targetId, String metadata, String ip,
                            String prevHash, String hash, Instant createdAt) {
        static EventView from(AuditEvent event) {
            return new EventView(event.getSeq(), event.getId().toString(), event.getActorEmail(),
                    event.getActionType(), event.getTargetType(), event.getTargetId(), event.getMetadata(),
                    event.getIp(), event.getPrevHash(), event.getHash(), event.getCreatedAt());
        }
    }

    public record AuditPage(List<EventView> items, long total, int page, int size) {
    }

    public record VerificationView(boolean valid, long records, String message, String headHash,
                                   Instant checkedAt) {
    }
}
