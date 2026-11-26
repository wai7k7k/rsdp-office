package com.rsdp.officeproduct.importer.office.dto;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Data
public class MeetingWizardStateDto {
    private String wizardId;
    private String floorId;
    private String zoneId;
    private String ruleVersion;
    private String latestRuleVersion;
    private String status;
    private String displayStatus;
    private Integer revision;
    private String currentNodeId;
    private SpaceSummary space;
    private JsonNode currentCard;
    private List<String> visitedNodeIds = new ArrayList<>();
    private JsonNode answers;
    private JsonNode review;
    private Integer canvasRevision;
    private String schemeToken;
    private Integer appliedCanvasRevision;
    private String selectedLayoutId;
    private String existingFurniturePolicy;
    private List<Issue> issues = new ArrayList<>();
    private List<String> availableActions = new ArrayList<>();

    @Data
    public static class SpaceSummary {
        private BigDecimal areaSquareMeters;
        private String areaBand;
        private String spaceFingerprint;
    }

    @Data
    public static class Issue {
        private String code;
        private String severity;
        private String message;

        public Issue() {}

        public Issue(String code, String severity, String message) {
            this.code = code;
            this.severity = severity;
            this.message = message;
        }
    }
}


