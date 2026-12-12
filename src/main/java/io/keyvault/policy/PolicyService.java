package io.keyvault.policy;

import io.keyvault.token.TokenPrincipal;
import io.keyvault.token.VirtualToken;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

/**
 * Central authorization decision for gateway traffic. Every check is evaluated server-side
 * on every request; nothing is trusted from the client.
 */
@Service
public class PolicyService {

    private final RateLimiter rateLimiter;
    private final BudgetService budgetService;

    public PolicyService(RateLimiter rateLimiter, BudgetService budgetService) {
        this.rateLimiter = rateLimiter;
        this.budgetService = budgetService;
    }

    public PolicyEvaluation evaluate(TokenPrincipal principal, String model, String clientIp,
                                     boolean enforceModelScope) {
        VirtualToken token = principal.token();

        if (enforceModelScope && model != null && !token.allowsModel(model)) {
            return PolicyEvaluation.deny(403, "model_not_allowed",
                    "This virtual key is not permitted to use model '" + model + "'", null);
        }

        if (!token.ipList().isEmpty()
                && token.ipList().stream().noneMatch(rule -> IpMatcher.matches(clientIp, rule))) {
            return PolicyEvaluation.deny(403, "ip_not_allowed",
                    "Request origin is not permitted for this virtual key", null);
        }

        RateLimiter.Decision rate = rateLimiter.check(token.getId().toString(), token.getRateLimitPerMin());
        if (!rate.allowed()) {
            return PolicyEvaluation.deny(429, "rate_limited",
                    "Rate limit exceeded (" + token.getRateLimitPerMin() + " requests/minute)", rate);
        }

        BigDecimal tokenSpend = budgetService.tokenMonthSpend(token.getId());
        if (token.getMonthlyBudgetUsd() != null && token.getMonthlyBudgetUsd().signum() > 0
                && tokenSpend.compareTo(token.getMonthlyBudgetUsd()) >= 0) {
            return PolicyEvaluation.deny(403, "budget_exceeded",
                    "Virtual key monthly budget of $" + token.getMonthlyBudgetUsd() + " is exhausted", rate);
        }

        if (principal.department() != null) {
            BigDecimal budget = budgetService.departmentBudget(principal.department().getId());
            if (budget != null && budget.signum() > 0) {
                BigDecimal spend = budgetService.departmentMonthSpend(principal.department().getId());
                if (spend.compareTo(budget) >= 0) {
                    return PolicyEvaluation.deny(403, "department_budget_exceeded",
                            "Department budget is exhausted for this billing period", rate);
                }
            }
        }

        return PolicyEvaluation.allow(rate);
    }
}
