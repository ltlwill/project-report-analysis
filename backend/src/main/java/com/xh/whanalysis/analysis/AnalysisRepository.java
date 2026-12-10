package com.xh.whanalysis.analysis;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class AnalysisRepository {

    private static final int QUERY_BATCH_SIZE = 500;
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
            "SELECT id, emp_id, emp_name, report_date, total_work_hours, approval_status "
                + "FROM erp_project_work_report "
                + "WHERE deleted = 0 AND `status` = 0 AND report_date BETWEEN ? AND ?",
            (rs, i) -> new ReportRow(
                rs.getString("id"),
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

    public List<ReportDetailRow> reportDetails(List<String> reportIds) {
        return queryInBatches(reportIds,
            "SELECT report_id, project_code, project_name FROM erp_project_work_report_detail "
                + "WHERE report_id IN (",
            ") AND deleted = 0 AND status = 0",
            (rs, i) -> new ReportDetailRow(
                rs.getString("report_id"), rs.getString("project_code"), rs.getString("project_name")));
    }

    public List<ProjectRow> projects(List<String> projectCodes) {
        return queryInBatches(projectCodes,
            "SELECT code AS project_code, name AS project_name, "
                + "DATE_FORMAT(start_date,'%Y-%m-%d') AS start_date, "
                + "DATE_FORMAT(end_date,'%Y-%m-%d') AS end_date "
                + "FROM erp_jd_plm_project WHERE folder_name IN ('02项目类') AND code IN (",
            ")",
            (rs, i) -> new ProjectRow(
                rs.getString("project_code"), rs.getString("project_name"),
                rs.getString("start_date"), rs.getString("end_date")));
    }

    public List<ProjectSummaryRow> projectSummaries() {
        return jdbc.query(
            "SELECT t1.code AS project_code, t1.name AS project_name, "
                + "t1.spec_model, t1.product_type, "
                + "DATE_FORMAT(t1.start_date,'%Y-%m-%d') AS start_date, "
                + "DATE_FORMAT(t1.end_date,'%Y-%m-%d') AS end_date, t2.total_work_hours, t2.times "
                + "FROM erp_jd_plm_project t1 LEFT JOIN ("
                + "SELECT t.project_code, COUNT(t.project_code) AS times, "
                + "SUM(t.work_hours) AS total_work_hours "
                + "FROM erp_project_work_report_detail t "
                + "WHERE t.status = 0 AND t.deleted = 0 GROUP BY t.project_code"
                + ") t2 ON t1.code = t2.project_code "
                + "WHERE t1.folder_name IN ('02项目类') "
                + "AND t1.life_stage NOT IN ('AK', 'AN') AND t1.start_date IS NOT NULL",
            (rs, i) -> new ProjectSummaryRow(
                rs.getString("project_code"), rs.getString("project_name"),
                rs.getString("spec_model"), rs.getString("product_type"),
                rs.getString("start_date"), rs.getString("end_date"),
                rs.getBigDecimal("total_work_hours"), rs.getInt("times")));
    }

    private <T> List<T> queryInBatches(List<String> keys, String prefix, String suffix, RowMapper<T> mapper) {
        List<String> values = keys.stream().filter(key -> key != null && !key.isBlank()).distinct().toList();
        List<T> rows = new ArrayList<>();
        for (int from = 0; from < values.size(); from += QUERY_BATCH_SIZE) {
            List<String> batch = values.subList(from, Math.min(from + QUERY_BATCH_SIZE, values.size()));
            String placeholders = String.join(",", Collections.nCopies(batch.size(), "?"));
            rows.addAll(jdbc.query(prefix + placeholders + suffix, mapper, batch.toArray()));
        }
        return rows;
    }

    public record ReportDetailRow(String reportId, String projectCode, String projectName) {
    }

    public record ProjectRow(String projectCode, String projectName, String startDate, String endDate) {
    }

    public record ProjectSummaryRow(
        String projectCode,
        String projectName,
        String specModel,
        String productType,
        String startDate,
        String endDate,
        BigDecimal totalWorkHours,
        int times
    ) {
    }

    public record ReportRow(
        String reportId,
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
