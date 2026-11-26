package com.rsdp.officeproduct.importer.office.service;

import com.fasterxml.jackson.databind.JsonNode;

/** Shared interpretation of wizard furniture allocations for cart and proposal validation. */
public final class MeetingWizardModuleSupport {
    private MeetingWizardModuleSupport() {}

    public static boolean requiresProcurement(JsonNode item) {
        if (item == null || item.path("meetingWizard").path("wizardId").asText().isBlank()) return true;
        return "PURCHASE".equals(item.path("meetingWizard").path("allocation").asText());
    }
}
