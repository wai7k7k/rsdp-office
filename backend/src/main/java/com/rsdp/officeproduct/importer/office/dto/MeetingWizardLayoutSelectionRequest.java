package com.rsdp.officeproduct.importer.office.dto;
import lombok.Data;
@Data public class MeetingWizardLayoutSelectionRequest {
 private Integer wizardRevision; private String layoutId; private String existingFurniturePolicy="ERROR";
}
