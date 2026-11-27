package com.rsdp.officeproduct.importer.office.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.rsdp.officeproduct.importer.office.entity.OfficeMeetingWizard;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

@Mapper
public interface OfficeMeetingWizardMapper extends BaseMapper<OfficeMeetingWizard> {

    @Select("""
        SELECT * FROM office_meeting_wizard
        WHERE floor_id = #{floorId} AND zone_id = #{zoneId}
        LIMIT 1
        """)
    OfficeMeetingWizard selectByZone(@Param("floorId") String floorId, @Param("zoneId") String zoneId);

    @Update("""
        UPDATE office_meeting_wizard
        SET current_node_id = #{currentNodeId},
            status = #{status},
            answers_json = CAST(#{answersJson} AS jsonb),
            requirements_json = CAST(#{requirementsJson} AS jsonb),
            requirements_fingerprint = #{requirementsFingerprint},
            selected_layout_id = CASE WHEN applied_canvas_revision IS NULL THEN NULL ELSE selected_layout_id END,
            revision = revision + 1,
            completed_at = #{completedAt},
            updated_by = #{updatedBy},
            updated_at = #{updatedAt}
        WHERE wizard_id = #{wizardId}
          AND revision = #{expectedRevision}
        """)
    int updateProgress(@Param("wizardId") String wizardId,
                       @Param("expectedRevision") Integer expectedRevision,
                       @Param("currentNodeId") String currentNodeId,
                       @Param("status") String status,
                       @Param("answersJson") String answersJson,
                       @Param("requirementsJson") String requirementsJson,
                       @Param("requirementsFingerprint") String requirementsFingerprint,
                       @Param("completedAt") LocalDateTime completedAt,
                       @Param("updatedBy") String updatedBy,
                       @Param("updatedAt") LocalDateTime updatedAt);

    @Update("""
        UPDATE office_meeting_wizard
        SET current_node_id = #{currentNodeId},
            status = 'SELECTING',
            layout_input_fingerprint = #{layoutInputFingerprint},
            layout_fingerprint = #{layoutFingerprint},
            applied_canvas_revision = #{appliedCanvasRevision},
            revision = revision + 1,
            completed_at = NULL,
            updated_by = #{updatedBy},
            updated_at = #{updatedAt}
        WHERE wizard_id = #{wizardId}
          AND revision = #{expectedRevision}
        """)
    int updateLayout(@Param("wizardId") String wizardId,
                     @Param("expectedRevision") Integer expectedRevision,
                     @Param("currentNodeId") String currentNodeId,
                     @Param("layoutInputFingerprint") String layoutInputFingerprint,
                     @Param("layoutFingerprint") String layoutFingerprint,
                     @Param("appliedCanvasRevision") Integer appliedCanvasRevision,
                     @Param("updatedBy") String updatedBy,
                     @Param("updatedAt") LocalDateTime updatedAt);

    @Update("""
        UPDATE office_meeting_wizard
        SET status='DRAFT', selected_layout_id=NULL, layout_input_fingerprint=NULL,
            layout_fingerprint=NULL, space_fingerprint=#{spaceFingerprint},
            base_canvas_revision=#{canvasRevision}, base_scheme_token=#{schemeToken},
            revision=revision+1, completed_at=NULL, updated_by=#{actor}, updated_at=#{updatedAt}
        WHERE wizard_id=#{wizardId} AND revision=#{expectedRevision}
          AND applied_canvas_revision IS NULL
        """)
    int rebaseUnappliedSpace(@Param("wizardId") String wizardId, @Param("expectedRevision") Integer expectedRevision,
        @Param("spaceFingerprint") String spaceFingerprint, @Param("canvasRevision") Integer canvasRevision,
        @Param("schemeToken") String schemeToken, @Param("actor") String actor,
        @Param("updatedAt") LocalDateTime updatedAt);
    @Update("""
        UPDATE office_meeting_wizard
        SET status='DRAFT', selected_layout_id=NULL, layout_input_fingerprint=#{inputFingerprint},
            layout_fingerprint=NULL, applied_canvas_revision=NULL, existing_furniture_policy=#{policy},
            base_canvas_revision=#{canvasRevision}, base_scheme_token=#{schemeToken}, revision=revision+1,
            completed_at=NULL, updated_by=#{actor}, updated_at=#{updatedAt}
        WHERE wizard_id=#{wizardId} AND revision=#{expectedRevision}
        """)
    int updateLayoutCandidates(@Param("wizardId") String wizardId, @Param("expectedRevision") Integer expectedRevision,
        @Param("inputFingerprint") String inputFingerprint, @Param("policy") String policy,
        @Param("canvasRevision") Integer canvasRevision, @Param("schemeToken") String schemeToken,
        @Param("actor") String actor, @Param("updatedAt") LocalDateTime updatedAt);

    @Update("""
        UPDATE office_meeting_wizard SET status='SELECTING', selected_layout_id=#{layoutId},
            layout_fingerprint=#{layoutFingerprint}, applied_canvas_revision=NULL, revision=revision+1,
            completed_at=NULL, updated_by=#{actor}, updated_at=#{updatedAt}
        WHERE wizard_id=#{wizardId} AND revision=#{expectedRevision}
        """)
    int selectDraftLayout(@Param("wizardId") String wizardId, @Param("expectedRevision") Integer expectedRevision,
        @Param("layoutId") String layoutId, @Param("layoutFingerprint") String layoutFingerprint,
        @Param("actor") String actor, @Param("updatedAt") LocalDateTime updatedAt);

    @Update("""
        UPDATE office_meeting_wizard SET revision=revision+1,
            status=CASE WHEN status='COMPLETED' THEN 'SELECTING' ELSE status END,
            applied_canvas_revision=CASE WHEN status='COMPLETED' THEN NULL ELSE applied_canvas_revision END,
            completed_at=NULL, updated_by=#{actor}, updated_at=#{updatedAt}
        WHERE wizard_id=#{wizardId} AND revision=#{expectedRevision}
        """)
    int touch(@Param("wizardId") String wizardId, @Param("expectedRevision") Integer expectedRevision,
        @Param("actor") String actor, @Param("updatedAt") LocalDateTime updatedAt);

    @Update("""
        UPDATE office_meeting_wizard SET status='COMPLETED', applied_canvas_revision=#{canvasRevision},
            revision=revision+1, completed_at=#{completedAt}, updated_by=#{actor}, updated_at=#{completedAt}
        WHERE wizard_id=#{wizardId} AND revision=#{expectedRevision}
        """)
    int completeDraft(@Param("wizardId") String wizardId, @Param("expectedRevision") Integer expectedRevision,
        @Param("canvasRevision") Integer canvasRevision, @Param("actor") String actor,
        @Param("completedAt") LocalDateTime completedAt);
    @Select("""
        SELECT l.objects_json FROM office_meeting_wizard w
        JOIN office_meeting_wizard_layout l ON l.wizard_id=w.wizard_id AND l.layout_id=w.selected_layout_id
        WHERE w.wizard_id=#{wizardId} AND w.floor_id=#{floorId}
          AND w.status='COMPLETED' AND w.applied_canvas_revision=#{canvasRevision}
        """)
    String selectAppliedLayoutJson(@Param("wizardId") String wizardId, @Param("floorId") String floorId,
                                   @Param("canvasRevision") Integer canvasRevision);
    @Delete("DELETE FROM office_meeting_wizard WHERE floor_id = #{floorId}")
    int deleteByFloor(@Param("floorId") String floorId);
}


