package com.rsdp.officeproduct.importer.office.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.rsdp.officeproduct.importer.config.JsonbTypeHandler;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName(value = "office_meeting_wizard", autoResultMap = true)
public class OfficeMeetingWizard {

    @TableId
    private String wizardId;
    private String floorId;
    private String zoneId;
    private String ruleVersion;
    private String status;
    private String currentNodeId;
    private Integer revision;
    private Integer baseCanvasRevision;
    private String baseSchemeToken;
    private String spaceFingerprint;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private String answersJson;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private String requirementsJson;

    private String requirementsFingerprint;
    private String layoutInputFingerprint;
    private String layoutFingerprint;
    private String selectedLayoutId;
    private String existingFurniturePolicy;
    private Integer appliedCanvasRevision;
    private String confirmedConfirmationId;
    private String createdBy;
    private String updatedBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime completedAt;
}

