package com.rsdp.officeproduct.importer.office.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.rsdp.officeproduct.importer.config.JsonbTypeHandler;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName(value = "office_meeting_wizard_selection", autoResultMap = true)
public class OfficeMeetingWizardSelection {
    @TableId private String selectionId;
    private String wizardId;
    private String groupId;
    private String layoutId;
    private String productId;
    private String variantId;
    private String rspuId;
    @TableField(typeHandler = JsonbTypeHandler.class) private String productSnapshotJson;
    private String constraintFingerprint;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
