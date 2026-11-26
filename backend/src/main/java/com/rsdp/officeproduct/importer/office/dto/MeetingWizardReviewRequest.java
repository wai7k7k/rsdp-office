package com.rsdp.officeproduct.importer.office.dto;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

@Data
public class MeetingWizardReviewRequest {
    private Integer wizardRevision;
    private JsonNode reviewInput;
}
