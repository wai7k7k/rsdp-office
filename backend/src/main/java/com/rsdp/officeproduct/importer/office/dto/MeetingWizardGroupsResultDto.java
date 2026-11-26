package com.rsdp.officeproduct.importer.office.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class MeetingWizardGroupsResultDto {
    private MeetingWizardStateDto wizard;
    private List<MeetingWizardGroupDto> groups = new ArrayList<>();
    private SelectionSummary summary = new SelectionSummary();
    private List<MeetingWizardStateDto.Issue> issues = new ArrayList<>();

    @Data
    public static class SelectionSummary {
        private int totalGroups;
        private int pendingGroups;
        private int selectedGroups;
        private int requiredCount;
        private int purchaseCount;
        private int selectedCount;
    }
}
