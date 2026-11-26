package com.rsdp.officeproduct.importer.office.dto;

import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.ArrayList;
import java.util.List;

@Data
@EqualsAndHashCode(callSuper = true)
public class MeetingWizardLayoutResultDto extends MeetingWizardGroupsResultDto {
    private CanvasDto canvas;
    private List<CartItemDto> cartItems = new ArrayList<>();
}
