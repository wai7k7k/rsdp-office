package com.rsdp.officeproduct.importer.office.dto;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class MeetingWizardAnswerRequest {
    private Integer wizardRevision;
    private List<String> optionIds = new ArrayList<>();
    private JsonNode values;
}
