package com.rsdp.officeproduct.importer.office.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.rsdp.officeproduct.importer.office.entity.OfficeMeetingWizardSelection;
import org.apache.ibatis.annotations.*;
import java.util.List;

@Mapper
public interface OfficeMeetingWizardSelectionMapper extends BaseMapper<OfficeMeetingWizardSelection> {
    @Select("SELECT * FROM office_meeting_wizard_selection WHERE wizard_id=#{wizardId} ORDER BY group_id")
    List<OfficeMeetingWizardSelection> selectByWizard(@Param("wizardId") String wizardId);
    @Select("SELECT * FROM office_meeting_wizard_selection WHERE wizard_id=#{wizardId} AND group_id=#{groupId}")
    OfficeMeetingWizardSelection selectByGroup(@Param("wizardId") String wizardId, @Param("groupId") String groupId);
    @Delete("DELETE FROM office_meeting_wizard_selection WHERE wizard_id=#{wizardId}")
    int deleteByWizard(@Param("wizardId") String wizardId);
    @Delete("DELETE FROM office_meeting_wizard_selection WHERE wizard_id=#{wizardId} AND group_id=#{groupId}")
    int deleteByGroup(@Param("wizardId") String wizardId, @Param("groupId") String groupId);
}
