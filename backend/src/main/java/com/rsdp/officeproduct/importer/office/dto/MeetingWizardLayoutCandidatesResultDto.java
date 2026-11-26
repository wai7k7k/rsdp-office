package com.rsdp.officeproduct.importer.office.dto;
import lombok.Data;
import java.util.*;
@Data public class MeetingWizardLayoutCandidatesResultDto {
 private MeetingWizardStateDto wizard; private List<MeetingWizardLayoutCandidateDto> candidates=new ArrayList<>();
 private List<MeetingWizardStateDto.Issue> issues=new ArrayList<>();
}
