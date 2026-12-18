// Codex 辅助实现。仅查询医生是否正在接诊，不读取病历或身份资料。
package org.openhis.ai;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
interface DraftMapper {
    @Select("""
            SELECT COUNT(*) FROM registration
            WHERE id = #{visitId} AND doctor_id = #{doctorId} AND status = 'ACTIVE'
            """)
    int activeVisit(@Param("visitId") long visitId, @Param("doctorId") long doctorId);
}
