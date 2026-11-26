package com.rsdp.officeproduct.importer.office.dto;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class MeetingWizardGroupDto {
    private String groupId;
    private String roleCode;
    private String name;
    private List<String> moduleIds = new ArrayList<>();
    private int requiredCount;
    private int reuseCount;
    private int purchaseCount;
    private int selectedCount;
    private boolean required;
    private String status;
    private ReservedFootprint reservedFootprint;
    private JsonNode selectedProduct;
    private String hardConstraintFingerprint;
    private List<MeetingWizardStateDto.Issue> issues = new ArrayList<>();

    @Data
    public static class ReservedFootprint {
        private String templateId;
        private String name;
        private double widthMm;
        private double depthMm;
        private String sizeSource;

        public ReservedFootprint() {}

        public ReservedFootprint(String templateId, String name, double widthMm, double depthMm, String sizeSource) {
            this.templateId = templateId;
            this.name = name;
            this.widthMm = widthMm;
            this.depthMm = depthMm;
            this.sizeSource = sizeSource;
        }
    }
}
