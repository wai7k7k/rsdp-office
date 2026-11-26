package com.rsdp.officeproduct.importer.office.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.rsdp.officeproduct.importer.office.entity.OfficeMeetingWizardLayout;
import org.apache.ibatis.annotations.*;
import java.util.List;

@Mapper
public interface OfficeMeetingWizardLayoutMapper extends BaseMapper<OfficeMeetingWizardLayout> {
    @Select("SELECT * FROM office_meeting_wizard_layout WHERE wizard_id=#{wizardId} ORDER BY sort_order, layout_id")
    List<OfficeMeetingWizardLayout> selectByWizard(@Param("wizardId") String wizardId);
    @Select("SELECT * FROM office_meeting_wizard_layout WHERE wizard_id=#{wizardId} AND layout_id=#{layoutId}")
    OfficeMeetingWizardLayout selectByWizardAndId(@Param("wizardId") String wizardId, @Param("layoutId") String layoutId);
    @Delete("DELETE FROM office_meeting_wizard_layout WHERE wizard_id=#{wizardId}")
    int deleteByWizard(@Param("wizardId") String wizardId);
}
