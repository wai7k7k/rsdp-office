package com.rsdp.officeproduct.importer.office.dto;
import lombok.Data;
@Data public class MeetingWizardCandidateRequest {
 private Integer wizardRevision; private String layoutId; private Integer limit=6; private String cursor;
}
