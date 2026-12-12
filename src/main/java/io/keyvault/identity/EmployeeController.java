package io.keyvault.identity;

import io.keyvault.auth.CurrentUser;
import io.keyvault.auth.SessionUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin")
public class EmployeeController {

    private final EmployeeService employeeService;
    private final CurrentUser currentUser;

    public EmployeeController(EmployeeService employeeService, CurrentUser currentUser) {
        this.employeeService = employeeService;
        this.currentUser = currentUser;
    }

    @GetMapping("/employees")
    public List<EmployeeService.EmployeeView> employees() {
        return employeeService.list();
    }

    @PostMapping("/employees")
    @ResponseStatus(HttpStatus.CREATED)
    public EmployeeService.EmployeeView createEmployee(@Valid @RequestBody CreateEmployeeBody body,
                                                       Authentication authentication) {
        return employeeService.create(new EmployeeService.CreateEmployeeRequest(
                body.employeeCode(), body.fullName(), body.email(), body.departmentId(), body.role(),
                body.password()), currentUser.require(authentication));
    }

    @PatchMapping("/employees/{id}/status")
    public EmployeeService.EmployeeView updateStatus(@PathVariable UUID id,
                                                     @Valid @RequestBody StatusBody body,
                                                     Authentication authentication) {
        return employeeService.updateStatus(id, body.status(), body.reason(),
                currentUser.require(authentication));
    }

    @GetMapping("/departments")
    public List<EmployeeService.DepartmentView> departments() {
        return employeeService.departments();
    }

    @PostMapping("/departments")
    @ResponseStatus(HttpStatus.CREATED)
    public EmployeeService.DepartmentView createDepartment(@Valid @RequestBody DepartmentBody body,
                                                           Authentication authentication) {
        return employeeService.createDepartment(new EmployeeService.CreateDepartmentRequest(
                body.code(), body.name(), body.monthlyBudgetUsd()), currentUser.require(authentication));
    }

    @PatchMapping("/departments/{id}/budget")
    public EmployeeService.DepartmentView updateBudget(@PathVariable UUID id,
                                                       @Valid @RequestBody BudgetBody body,
                                                       Authentication authentication) {
        return employeeService.updateBudget(id, body.monthlyBudgetUsd(), currentUser.require(authentication));
    }

    @GetMapping("/me")
    public SessionUser me(Authentication authentication) {
        return SessionUser.from(currentUser.require(authentication));
    }

    public record CreateEmployeeBody(
            @NotBlank @Size(max = 32) String employeeCode,
            @NotBlank @Size(max = 160) String fullName,
            @Email @NotBlank String email,
            @NotNull UUID departmentId,
            Role role,
            @NotBlank @Size(min = 12, max = 72) String password) {
    }

    public record StatusBody(@NotBlank String status, @Size(max = 240) String reason) {
    }

    public record DepartmentBody(@NotBlank @Size(max = 32) String code,
                                 @NotBlank @Size(max = 120) String name,
                                 @DecimalMin("0") BigDecimal monthlyBudgetUsd) {
    }

    public record BudgetBody(@NotNull @DecimalMin("0") BigDecimal monthlyBudgetUsd) {
    }
}
