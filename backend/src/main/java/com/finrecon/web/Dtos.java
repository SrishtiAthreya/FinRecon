package com.finrecon.web;

import com.finrecon.core.model.SignConvention;
import com.finrecon.core.model.SourceType;
import com.finrecon.domain.Enums;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Request/response shapes of the REST API. Entities with secrets (users) never leave the service layer. */
public final class Dtos {

    private Dtos() {
    }

    // ---- auth & users -------------------------------------------------------------------------------
    public record RegisterRequest(@NotBlank @Size(max = 160) String organizationName,
                                  @NotBlank @Size(max = 160) String fullName,
                                  @NotBlank @Email String email,
                                  @NotBlank @Size(min = 8, max = 100) String password,
                                  @Pattern(regexp = "[A-Z]{3}") String baseCurrency) {
    }

    public record LoginRequest(@NotBlank @Email String email, @NotBlank String password) {
    }

    public record UserView(Long id, String email, String fullName, Enums.Role role, boolean active,
                           Long organizationId, String organizationName) {
    }

    public record AuthResponse(String token, long expiresInMinutes, UserView user) {
    }

    public record CreateUserRequest(@NotBlank @Email String email, @NotBlank @Size(max = 160) String fullName,
                                    @NotBlank @Size(min = 8, max = 100) String password, @NotNull Enums.Role role) {
    }

    public record UpdateUserRequest(Enums.Role role, Boolean active) {
    }

    // ---- sources --------------------------------------------------------------------------------------
    public record SourceRequest(@NotBlank @Size(max = 120) String name, @NotNull SourceType sourceType,
                                @Pattern(regexp = "[A-Z]{3}") String currency, SignConvention signConvention,
                                Boolean invertDirection, Boolean analyticsPrimary) {
    }

    // ---- ingestion ------------------------------------------------------------------------------------
    /** mapping: canonical field name -> file header. */
    public record MappingRequest(@NotEmpty Map<String, String> mapping, Boolean saveTemplate) {
    }

    // ---- transactions ---------------------------------------------------------------------------------
    public record CategoryRequest(@NotBlank @Size(max = 80) String category) {
    }

    public record NoteRequest(@Size(max = 500) String note) {
    }

    // ---- reconciliation -------------------------------------------------------------------------------
    public record RunRequest(@NotBlank @Pattern(regexp = "\\d{4}-(0[1-9]|1[0-2])") String periodKey,
                             @NotNull Long sourceAId, @NotNull Long sourceBId) {
    }

    public record ManualMatchRequest(@NotEmpty List<Long> transactionIdsA, @NotEmpty List<Long> transactionIdsB,
                                     @Size(max = 500) String note) {
    }

    // ---- exceptions -----------------------------------------------------------------------------------
    public record AssignRequest(Long userId) {
    }

    public record ResolveRequest(@NotNull Enums.Resolution resolution, @Size(max = 1000) String note) {
    }

    // ---- rules ----------------------------------------------------------------------------------------
    public record RulesRequest(@Min(0) @Max(30) int dateToleranceDays,
                               @NotNull @DecimalMin("0") BigDecimal amountToleranceAbs,
                               @NotNull @DecimalMin("0") @DecimalMax("10") BigDecimal amountTolerancePct,
                               @NotNull @DecimalMin("50") @DecimalMax("100") BigDecimal autoMatchScore,
                               @NotNull @DecimalMin("30") @DecimalMax("100") BigDecimal suggestScore,
                               boolean groupMatching, @Min(2) @Max(6) int maxGroupSize,
                               @Min(0) @Max(15) int duplicateWindowDays,
                               @NotNull @DecimalMin("0.5") @DecimalMax("1") BigDecimal duplicateThreshold,
                               @NotNull @DecimalMin("0") BigDecimal highValueThreshold) {
    }

    // ---- learning -------------------------------------------------------------------------------------
    public record CategoryRuleRequest(@NotBlank String counterparty, @NotBlank @Size(max = 80) String category) {
    }
}
