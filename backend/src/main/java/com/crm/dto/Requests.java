package com.crm.dto;

import com.crm.domain.ActivityType;
import com.crm.domain.LeadSource;
import com.crm.domain.Role;
import com.crm.domain.Stage;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;

/** Request bodies accepted by the REST API. */
public final class Requests {

    private Requests() {}

    public record Login(@NotBlank @Email String email, @NotBlank String password) {}

    public record CreateUser(@NotBlank @Size(max = 120) String name,
                             @NotBlank @Email @Size(max = 160) String email,
                             @NotBlank @Size(min = 6, max = 72) String password,
                             @Size(max = 40) String phone,
                             Role role) {}

    /** Blank password means "keep the current one". */
    public record UpdateUser(@NotBlank @Size(max = 120) String name,
                             @NotBlank @Email @Size(max = 160) String email,
                             @Size(max = 72) String password,
                             @Size(max = 40) String phone,
                             boolean active) {}

    public record SaveClient(@NotBlank @Size(max = 160) String name,
                             @Size(max = 160) String company,
                             @Size(max = 160) String email,
                             @Size(max = 40) String phone,
                             @Size(max = 5000) String notes,
                             Stage stage,
                             LeadSource source,
                             @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal expectedValue,
                             @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal closedValue,
                             /* Admin only, on create: who the client belongs to. Ignored for marketing persons. */
                             Long ownerId,
                             /* On update: the version the edit was based on; a mismatch means someone else saved first. */
                             Long version) {}

    public record ChangeStage(@NotNull Stage stage,
                              @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal closedValue) {}

    public record Reassign(@NotNull Long ownerId) {}

    public record LogActivity(@NotNull ActivityType type, @NotBlank @Size(max = 5000) String description, Instant occurredAt) {}

    public record ChangePassword(@NotBlank String currentPassword, @NotBlank @Size(min = 6, max = 72) String newPassword) {}

    public record SaveTarget(@NotNull @Pattern(regexp = "\\d{4}-\\d{2}") String month,
                             @NotNull @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal revenueTarget,
                             @NotNull @PositiveOrZero @Max(100_000) Integer conversionsTarget) {}

    public record CreateFollowUp(@NotBlank @Size(max = 255) String title, @NotNull Instant dueAt) {}
}
