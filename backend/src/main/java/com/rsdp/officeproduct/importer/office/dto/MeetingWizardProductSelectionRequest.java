package com.rsdp.officeproduct.importer.office.dto;
import lombok.Data;
@Data public class MeetingWizardProductSelectionRequest {
 private Integer wizardRevision; private String layoutId; private String rspuId; private String variantId;
 private String constraintFingerprint;
}
