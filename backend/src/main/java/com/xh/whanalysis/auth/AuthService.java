package com.xh.whanalysis.auth;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.xh.whanalysis.auth.dto.LoginRequest;
import com.xh.whanalysis.auth.dto.LoginResponse;
import com.xh.whanalysis.auth.dto.UserInfo;
import com.xh.whanalysis.common.BizException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class AuthService {

    private static final String LOGIN_FAILED = "账号或密码不正确";
    private static final String NOT_ACTIVE = "无权限";
    private static final String WORK_STATUS_ACTIVE = "在职";
    private static final String NOTIFY_ROLE = "工时填报数据分析管理员";

    private final JdbcTemplate jdbc;

    public AuthService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public LoginResponse login(LoginRequest request) {
        String empNo = StrUtil.trim(request.empNo());
        String password = request.password();
        if (StrUtil.isBlank(empNo) || StrUtil.isEmpty(password)) {
            throw new BizException(LOGIN_FAILED);
        }

        // 账号即工号；库表排序规则为 _ci，工号大小写不敏感；同一工号存在多条记录时优先取最近入职的一条
        List<EmployeeRow> employees = jdbc.query(
            "SELECT emp_no, emp_name, default_pwd, work_status FROM erp_st_emp_base_info "
                + "WHERE emp_no = ? ORDER BY entry_date DESC",
            (rs, i) -> new EmployeeRow(
                rs.getString("emp_no"),
                rs.getString("emp_name"),
                rs.getString("default_pwd"),
                rs.getString("work_status")),
            empNo);
        if (CollUtil.isEmpty(employees)) {
            throw new BizException(LOGIN_FAILED);
        }

        // 第一步：先判在职状态，离职账号直接拒绝，不进入密码比对
        List<EmployeeRow> activeEmployees = employees.stream()
            .filter(row -> StrUtil.equals(StrUtil.trim(row.workStatus()), WORK_STATUS_ACTIVE))
            .toList();
        if (CollUtil.isEmpty(activeEmployees)) {
            throw new BizException(NOT_ACTIVE);
        }

        // 第二步：比对密码。密码变更表存在记录则视为已改密码，只认变更后密码，不再回退默认密码；
        // 变更表无记录才用默认密码。离职再入职的重复工号取最近入职的在职记录
        List<String> changedPwds = jdbc.query(
            "SELECT password FROM erp_st_employee_pwd "
                + "WHERE emp_no = ? AND status = 0 AND deleted = 0 ORDER BY id DESC LIMIT 1",
            (rs, i) -> rs.getString(1),
            empNo);

        EmployeeRow matched = null;
        if (CollUtil.isNotEmpty(changedPwds)) {
            if (StrUtil.equals(changedPwds.get(0), password)) {
                matched = activeEmployees.get(0);
            }
        } else {
            for (EmployeeRow row : activeEmployees) {
                if (StrUtil.equals(row.defaultPwd(), password)) {
                    matched = row;
                    break;
                }
            }
        }
        if (matched == null) {
            throw new BizException(LOGIN_FAILED);
        }

        StpUtil.login(matched.empNo());
        SaSession session = StpUtil.getSession();
        session.set("name", StrUtil.nullToEmpty(matched.name()));
        session.set("workStatus", StrUtil.nullToEmpty(matched.workStatus()));
        return new LoginResponse(
            StpUtil.getTokenValue(),
            matched.empNo(),
            StrUtil.nullToEmpty(matched.name()));
    }

    public UserInfo currentUser() {
        StpUtil.checkLogin();
        SaSession session = StpUtil.getSession();
        return new UserInfo(
            StpUtil.getLoginIdAsString(),
            StrUtil.nullToEmpty(session.getString("name")),
            StrUtil.nullToEmpty(session.getString("workStatus")));
    }

    /** 通知发送权限：当前登录工号在系统用户中拥有「工时填报数据分析管理员」角色 */
    public boolean canNotify() {
        StpUtil.checkLogin();
        Integer count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM system_user_role t1 "
                + "JOIN system_users t2 ON t1.user_id = t2.id "
                + "JOIN system_role t3 ON t1.role_id = t3.id "
                + "WHERE t2.username = ? AND t3.name = ? "
                + "AND t1.deleted = 0 AND t2.status = 0 AND t2.deleted = 0 "
                + "AND t3.status = 0 AND t3.deleted = 0",
            Integer.class,
            StpUtil.getLoginIdAsString(),
            NOTIFY_ROLE);
        return count != null && count > 0;
    }

    private record EmployeeRow(String empNo, String name, String defaultPwd, String workStatus) {
    }
}
