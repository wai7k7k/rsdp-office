package com.rsdp.officeproduct.importer.office.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.rsdp.officeproduct.importer.office.entity.OfficeCart;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface OfficeCartMapper extends BaseMapper<OfficeCart> {
    @Delete("DELETE FROM office_cart WHERE project_id = #{floorId} AND zone_id = #{zoneId}")
    int deleteByZone(@Param("floorId") String floorId, @Param("zoneId") String zoneId);
}
