// Codex 辅助实现。账号、患者与挂号的授权依据只来自本地业务库。
package org.openhis.common.security;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Select;

@Mapper
interface AccountMapper {
    String ACTIVE = """
        SELECT id, username, display_name AS displayName, role_code AS roleName, department_id AS departmentId
          FROM employee WHERE enabled = 1 AND
        """;

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(ACTIVE + " username = #{username}")
    Actor byName(String username);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(ACTIVE + " id = #{id}")
    Actor byId(long id);

    // 只返回受权的患者目录字段。病历正文、诊断和其他挂号资料不进入此查询。
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("""
        SELECT p.chart_no, p.patient_name, p.identity_no, p.phone
          FROM patient p
         WHERE p.id = #{id} AND (
            #{role} = 'REGISTRATION'
            OR (#{role} = 'PATIENT' AND p.account_id = #{account})
            OR (#{role} = 'DOCTOR' AND EXISTS (
                SELECT 1 FROM registration r
                WHERE r.patient_id = p.id AND r.doctor_id = #{account}
                  AND r.status IN ('WAITING','ACTIVE','FINISHED')
            ))
         )
        """)
    PatientRow patient(@Param("id") long id, @Param("account") long account, @Param("role") String role);

    record PatientRow(String chartNo, String name, String identityNo, String phone) {}
}
