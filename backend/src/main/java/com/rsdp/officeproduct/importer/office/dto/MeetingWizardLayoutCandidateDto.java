package com.rsdp.officeproduct.importer.office.dto;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;
import java.util.*;
@Data public class MeetingWizardLayoutCandidateDto {
 private String layoutId; private String name; private String layoutFingerprint; private JsonNode zone;
 private JsonNode objects; private JsonNode metrics;
}
