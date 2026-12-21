package io.github.kaltist.guarddemo;

import io.github.kaltist.toolguard.ApprovalRecord;
import io.github.kaltist.toolguard.ApprovalStore;
import io.github.kaltist.toolguard.AuditEvent;
import io.github.kaltist.toolguard.GuardContext;
import io.github.kaltist.toolguard.ListAuditSink;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * HTTP surface of the demo: chat, pending approvals (approve / reject), and audit trail.
 */
@RestController
@RequestMapping("/api")
public class GuardDemoController {

    private final AgentService agentService;
    private final ApprovalStore approvalStore;
    private final ListAuditSink auditSink;

    public GuardDemoController(AgentService agentService, ApprovalStore approvalStore, ListAuditSink auditSink) {
        this.agentService = agentService;
        this.approvalStore = approvalStore;
        this.auditSink = auditSink;
    }

    @PostMapping("/chat")
    public AgentService.AgentResult chat(@RequestBody ChatRequest request, HttpServletRequest servletRequest) {
        GuardContext context = DemoIdentity.from(servletRequest);
        return agentService.chat(request.message(), context);
    }

    @GetMapping("/approvals")
    public List<ApprovalRecord> approvals() {
        return approvalStore.list();
    }

    @PostMapping("/approvals/{id}/approve")
    public ApprovalRecord approve(@PathVariable String id, HttpServletRequest servletRequest) {
        GuardContext actor = requireApprover(servletRequest);
        return approvalStore.approve(id, actor.userId());
    }

    @PostMapping("/approvals/{id}/reject")
    public ApprovalRecord reject(@PathVariable String id, HttpServletRequest servletRequest) {
        GuardContext actor = requireApprover(servletRequest);
        return approvalStore.reject(id, actor.userId());
    }

    @GetMapping("/audit")
    public List<AuditEvent> audit(@RequestParam(defaultValue = "50") int limit) {
        List<AuditEvent> events = auditSink.events();
        int size = events.size();
        int from = Math.max(0, size - Math.max(1, limit));
        return events.subList(from, size);
    }

    private GuardContext requireApprover(HttpServletRequest request) {
        GuardContext context = DemoIdentity.from(request);
        if (!context.hasRole("approver") && !context.hasRole("admin")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "approver role required");
        }
        return context;
    }

    public record ChatRequest(String message) {
    }
}
