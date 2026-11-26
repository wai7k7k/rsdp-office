package com.rsdp.officeproduct.importer.office.dto;

import lombok.Data;

@Data
public class MeetingWizardLayoutRequest {
    private Integer wizardRevision;
    private Integer canvasRevision;
    private String schemeToken;
    /** ERROR preserves existing furniture; REPLACE_ZONE is an explicit destructive confirmation. */
    private String existingFurniturePolicy = "ERROR";
}
