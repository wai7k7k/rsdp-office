package com.rsdp.officeproduct.importer.office.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.rsdp.officeproduct.importer.config.JsonbTypeHandler;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName(value = "office_meeting_wizard_layout", autoResultMap = true)
public class OfficeMeetingWizardLayout {
    @TableId private String layoutId;
    private String wizardId;
    private String candidateKey;
    private String name;
    @TableField(typeHandler = JsonbTypeHandler.class) private String objectsJson;
    @TableField(typeHandler = JsonbTypeHandler.class) private String metricsJson;
    private String inputFingerprint;
    private String layoutFingerprint;
    private Integer sortOrder;
    private LocalDateTime createdAt;
}
