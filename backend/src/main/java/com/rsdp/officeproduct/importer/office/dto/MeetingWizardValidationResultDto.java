package com.rsdp.officeproduct.importer.office.dto;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.math.BigDecimal;
import java.util.*;
@Data @EqualsAndHashCode(callSuper=true) public class MeetingWizardValidationResultDto extends MeetingWizardGroupsResultDto {
 private boolean canConfirm; private List<ProcurementLine> procurement=new ArrayList<>(); private BigDecimal goodsTotal=BigDecimal.ZERO;
 private boolean priceComplete=true; private BigDecimal budgetRemaining; private String budgetMode="NONE"; private String deliveryStatus="NOT_REQUIRED";
 private CanvasDto canvas; private List<CartItemDto> cartItems=new ArrayList<>();
 @Data public static class ProcurementLine { private String groupId; private String roleCode; private String productId;
  private String variantId; private String name; private int demandQty; private int reuseQty; private int netQty;
  private BigDecimal unitPrice; private BigDecimal subtotal; private String status; }
}
