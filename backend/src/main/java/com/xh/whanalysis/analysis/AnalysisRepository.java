package com.xh.whanalysis.analysis;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AnalysisRepository {

    private final JdbcTemplate jdbc;

    public AnalysisRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 研发名单：工时填报表中出现过的人员（启用状态，不区分审批结果） */
    private static final String ROSTER_SQL =
        "SELECT emp_id, MAX(emp_name) AS emp_name FROM erp_project_work_report "
            + "WHERE deleted = 0 AND `status` = 0 GROUP BY emp_id";

    public String[] availableRange() {
        return jdbc.queryForObject(
            "SELECT MIN(work_date), MAX(work_date) FROM erp_emp_attendance_view",
            (rs, i) -> new String[] {rs.getString(1), rs.getString(2)});
    }

    public List<String> datesBetween(String start, String end) {
        return jdbc.queryForList(
            "SELECT DISTINCT work_date FROM erp_emp_attendance_view "
                + "WHERE work_date BETWEEN ? AND ? ORDER BY work_date",
            String.class, start, end);
    }

    public List<String> availableMonths() {
        return jdbc.queryForList(
            "SELECT DISTINCT DATE_FORMAT(work_date, '%Y-%m') FROM erp_emp_attendance_view ORDER BY 1",
            String.class);
    }

    public List<RosterRow> roster() {
        return jdbc.query(ROSTER_SQL,
            (rs, i) -> new RosterRow(rs.getString("emp_id"), rs.getString("emp_name")));
    }

    public List<AttendanceRow> attendance(String start, String end) {
        return jdbc.query(
            "SELECT a.work_date, a.emp_no, a.emp_name, a.work_type, a.total_work_hours, a.work_hours "
                + "FROM erp_emp_attendance_view a JOIN (" + ROSTER_SQL + ") r ON r.emp_id = a.emp_no "
                + "WHERE a.work_date BETWEEN ? AND ?",
            (rs, i) -> new AttendanceRow(
                rs.getString("work_date"),
                rs.getString("emp_no"),
                rs.getString("emp_name"),
                rs.getString("work_type"),
                rs.getBigDecimal("total_work_hours"),
                rs.getBigDecimal("work_hours")),
            start, end);
    }

    public List<ReportRow> reports(String start, String end) {
        return jdbc.query(
            "SELECT emp_id, emp_name, report_date, total_work_hours, approval_status "
                + "FROM erp_project_work_report "
                + "WHERE deleted = 0 AND `status` = 0 AND report_date BETWEEN ? AND ?",
            (rs, i) -> new ReportRow(
                rs.getString("emp_id"),
                rs.getString("emp_name"),
                rs.getString("report_date"),
                rs.getBigDecimal("total_work_hours"),
                rs.getInt("approval_status")),
            start, end);
    }

    public List<BaseRow> baseRows() {
        return jdbc.query(
            "SELECT b.emp_no, b.emp_name, b.salary_type, b.emp_type, b.entry_date, b.leave_date, "
                + "b.transfer_date, b.work_status "
                + "FROM erp_st_emp_base_info b JOIN (" + ROSTER_SQL + ") r ON r.emp_id = b.emp_no",
            (rs, i) -> new BaseRow(
                rs.getString("emp_no"),
                rs.getString("emp_name"),
                rs.getString("salary_type"),
                rs.getString("emp_type"),
                rs.getString("entry_date"),
                rs.getString("leave_date"),
                rs.getString("transfer_date"),
                rs.getString("work_status")));
    }

    public List<SalaryChangeRow> salaryChanges() {
        return jdbc.query(
            "SELECT s.emp_no, s.salary_type, s.start_date, s.end_date "
                + "FROM erp_rd_emp_salary_type_change_record s JOIN (" + ROSTER_SQL + ") r ON r.emp_id = s.emp_no "
                + "WHERE s.deleted = 0",
            (rs, i) -> new SalaryChangeRow(
                rs.getString("emp_no"),
                rs.getString("salary_type"),
                rs.getString("start_date"),
                rs.getString("end_date")));
    }

    /** 离职人员薪资类型补充维护表（含重复行，由服务层去重） */
    public List<SalaryTypeInfoRow> salaryTypeInfos() {
        return jdbc.query(
            "SELECT i.emp_no, i.salary_type "
                + "FROM erp_emp_salary_type_info i JOIN (" + ROSTER_SQL + ") r ON r.emp_id = i.emp_no "
                + "WHERE i.emp_no IS NOT NULL AND TRIM(i.emp_no) <> ''",
            (rs, i) -> new SalaryTypeInfoRow(
                rs.getString("emp_no"),
                rs.getString("salary_type")));
    }

    public List<RdTypeChangeRow> rdTypeChanges() {
        return jdbc.query(
            "SELECT t.emp_no, t.rd_type, t.start_date, t.end_date "
                + "FROM erp_rd_emp_rd_type_change_record t JOIN (" + ROSTER_SQL + ") r ON r.emp_id = t.emp_no "
                + "WHERE t.deleted = 0",
            (rs, i) -> new RdTypeChangeRow(
                rs.getString("emp_no"),
                rs.getString("rd_type"),
                rs.getString("start_date"),
                rs.getString("end_date")));
    }

    public record RosterRow(String empNo, String name) {
    }

    public record AttendanceRow(
        String date,
        String empNo,
        String empName,
        String workType,
        BigDecimal totalHours,
        BigDecimal workHours
    ) {
    }

    public record ReportRow(
        String empId,
        String empName,
        String reportDate,
        BigDecimal totalWorkHours,
        int approvalStatus
    ) {
    }

    public record BaseRow(
        String empNo,
        String empName,
        String salaryType,
        String empType,
        String entryDate,
        String leaveDate,
        String transferDate,
        String workStatus
    ) {
    }

    public record SalaryChangeRow(
        String empNo,
        String salaryType,
        String startDate,
        String endDate
    ) {
    }

    public record SalaryTypeInfoRow(
        String empNo,
        String salaryType
    ) {
    }

    public record RdTypeChangeRow(
        String empNo,
        String rdType,
        String startDate,
        String endDate
    ) {
    }
}
