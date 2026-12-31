package com.project.ingestion.model;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class ManualDecisionRequest {
    @NotBlank
    private String decision; // APPROVE or REJECT
    private String reviewer;
    private String notes;
}
