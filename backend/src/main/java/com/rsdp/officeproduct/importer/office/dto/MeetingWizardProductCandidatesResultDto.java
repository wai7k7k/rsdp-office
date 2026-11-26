package com.rsdp.officeproduct.importer.office.dto;
import lombok.Data;
import java.math.BigDecimal;
import java.util.*;
@Data public class MeetingWizardProductCandidatesResultDto {
 private String groupId; private String constraintFingerprint; private String catalogFingerprint;
 private String nextCursor; private boolean hasMore; private List<Item> candidates=new ArrayList<>();
 private Map<String,Integer> filterSummary=new LinkedHashMap<>(); private Map<String,Integer> excludedByReason=new LinkedHashMap<>(); private List<MeetingWizardStateDto.Issue> issues=new ArrayList<>();
 @Data public static class Item { private ModuleRecommendationDto.Candidate match; private int quantity;
  private BigDecimal unitPrice; private BigDecimal subtotal; private List<String> matchReasons=new ArrayList<>(); }
}
