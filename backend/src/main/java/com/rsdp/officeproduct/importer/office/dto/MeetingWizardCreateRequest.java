package com.rsdp.officeproduct.importer.office.dto;

import lombok.Data;

@Data
public class MeetingWizardCreateRequest {
    private Integer baseCanvasRevision;
    private String schemeToken;
}
