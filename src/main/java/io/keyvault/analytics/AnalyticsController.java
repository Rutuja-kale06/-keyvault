package io.keyvault.analytics;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin")
public class AnalyticsController {

    private final AnalyticsService analyticsService;

    public AnalyticsController(AnalyticsService analyticsService) {
        this.analyticsService = analyticsService;
    }

    @GetMapping("/overview")
    public AnalyticsService.Overview overview(@RequestParam(defaultValue = "14") int days) {
        return analyticsService.overview(days);
    }

    @GetMapping("/requests")
    public AnalyticsService.PageResult<AnalyticsService.RequestRow> requests(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String decision,
            @RequestParam(required = false) String model,
            @RequestParam(required = false) UUID userId,
            @RequestParam(required = false) String provider,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(required = false) String q) {
        return analyticsService.requests(decision, model, userId, provider, from, to, q, page, size);
    }

    @GetMapping("/requests/{id}")
    public AnalyticsService.RequestRow request(@PathVariable UUID id) {
        return analyticsService.request(id);
    }

    @GetMapping("/usage/models")
    public List<AnalyticsService.ModelUsage> models(@RequestParam(defaultValue = "30") int days) {
        return analyticsService.topModels(days);
    }

    @GetMapping("/usage/departments")
    public List<AnalyticsService.DepartmentUsage> departments() {
        return analyticsService.departments();
    }
}
