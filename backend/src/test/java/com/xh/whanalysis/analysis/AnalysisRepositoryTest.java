package com.xh.whanalysis.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.xh.whanalysis.analysis.AnalysisRepository.ProjectRow;
import com.xh.whanalysis.analysis.AnalysisRepository.ProjectSummaryRow;
import com.xh.whanalysis.analysis.AnalysisRepository.ReportDetailRow;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class AnalysisRepositoryTest {
    @Test
    void reportsSelectAndMapStringIdWithoutChangingExistingFiltersOrValues() throws Exception {
        RecordingJdbc jdbc = new RecordingJdbc();
        ResultSet row = mock(ResultSet.class);
        when(row.getString("id")).thenReturn("9007199254740993");
        when(row.getString("emp_id")).thenReturn("9007199254740995");
        when(row.getString("emp_name")).thenReturn("员工");
        when(row.getString("report_date")).thenReturn("2026-08-15");
        when(row.getBigDecimal("total_work_hours")).thenReturn(new BigDecimal("8.5"));
        when(row.getInt("approval_status")).thenReturn(1);
        jdbc.rows = List.of(row);

        var reports = new AnalysisRepository(jdbc).reports("2026-08-01", "2026-08-31");

        assertEquals("9007199254740993", reports.get(0).reportId());
        assertEquals("9007199254740995", reports.get(0).empId());
        assertEquals("员工", reports.get(0).empName());
        assertEquals("2026-08-15", reports.get(0).reportDate());
        assertEquals(new BigDecimal("8.5"), reports.get(0).totalWorkHours());
        assertEquals(1, reports.get(0).approvalStatus());
        assertEquals("SELECT id, emp_id, emp_name, report_date, total_work_hours, approval_status "
            + "FROM erp_project_work_report WHERE deleted = 0 AND `status` = 0 AND report_date BETWEEN ? AND ?", jdbc.calls.get(0).sql());
        assertEquals(List.of("2026-08-01", "2026-08-31"), jdbc.calls.get(0).args());
    }

    @Test
    void detailsBindChunksAndApplyOnlyRequiredFiltersWithoutHoursFiltering() throws Exception {
        RecordingJdbc jdbc = new RecordingJdbc();
        ResultSet row = mock(ResultSet.class);
        when(row.getString("report_id")).thenReturn("9007199254740993");
        when(row.getString("project_code")).thenReturn("P1");
        when(row.getString("project_name")).thenReturn("明细名");
        jdbc.rows = List.of(row);
        List<String> ids = ids("report-");
        ids.set(1000, "9007199254740993' OR '1'='1");

        var details = new AnalysisRepository(jdbc).reportDetails(ids);

        assertEquals(List.of(
            new ReportDetailRow("9007199254740993", "P1", "明细名"),
            new ReportDetailRow("9007199254740993", "P1", "明细名"),
            new ReportDetailRow("9007199254740993", "P1", "明细名")), details);
        assertChunks(jdbc, ids, "SELECT report_id, project_code, project_name FROM erp_project_work_report_detail WHERE report_id IN (",
            ") AND deleted = 0 AND status = 0");
    }

    @Test
    void projectsBindChunksAndKeepFolderFilterWithoutInventingStatusOrDeletedFilters() throws Exception {
        RecordingJdbc jdbc = new RecordingJdbc();
        ResultSet row = mock(ResultSet.class);
        when(row.getString("project_code")).thenReturn("P1");
        when(row.getString("project_name")).thenReturn("主表名");
        when(row.getString("start_date")).thenReturn("2026-08-15");
        when(row.getString("end_date")).thenReturn(null);
        jdbc.rows = List.of(row);
        List<String> codes = ids("code-");
        codes.set(1000, "P') OR 1=1 --");

        var projects = new AnalysisRepository(jdbc).projects(codes);

        assertEquals(List.of(new ProjectRow("P1", "主表名", "2026-08-15", null),
            new ProjectRow("P1", "主表名", "2026-08-15", null),
            new ProjectRow("P1", "主表名", "2026-08-15", null)), projects);
        assertChunks(jdbc, codes, "SELECT code AS project_code, name AS project_name, "
            + "DATE_FORMAT(start_date,'%Y-%m-%d') AS start_date, DATE_FORMAT(end_date,'%Y-%m-%d') AS end_date "
            + "FROM erp_jd_plm_project WHERE folder_name IN ('02项目类') AND code IN (", ")");
    }

    @Test
    void projectSummariesKeepProjectScopeFiltersAndMapNullableColumns() throws Exception {
        RecordingJdbc jdbc = new RecordingJdbc();
        ResultSet row = mock(ResultSet.class);
        when(row.getString("project_code")).thenReturn("P1");
        when(row.getString("project_name")).thenReturn("项目一");
        when(row.getString("spec_model")).thenReturn("M1");
        when(row.getString("product_type")).thenReturn(null);
        when(row.getString("start_date")).thenReturn("2026-01-01");
        when(row.getString("end_date")).thenReturn(null);
        when(row.getBigDecimal("total_work_hours")).thenReturn(null);
        when(row.getInt("times")).thenReturn(0);
        jdbc.rows = List.of(row);

        var rows = new AnalysisRepository(jdbc).projectSummaries();

        assertEquals(List.of(new ProjectSummaryRow("P1", "项目一", "M1", null, "2026-01-01", null, null, 0)), rows);
        assertEquals("SELECT t1.code AS project_code, t1.name AS project_name, t1.spec_model, t1.product_type, "
            + "DATE_FORMAT(t1.start_date,'%Y-%m-%d') AS start_date, DATE_FORMAT(t1.end_date,'%Y-%m-%d') AS end_date, "
            + "t2.total_work_hours, t2.times FROM erp_jd_plm_project t1 LEFT JOIN ("
            + "SELECT t.project_code, COUNT(t.project_code) AS times, SUM(t.work_hours) AS total_work_hours "
            + "FROM erp_project_work_report_detail t "
            + "WHERE t.status = 0 AND t.deleted = 0 GROUP BY t.project_code"
            + ") t2 ON t1.code = t2.project_code "
            + "WHERE t1.folder_name IN ('02项目类') "
            + "AND t1.life_stage NOT IN ('AK', 'AN') AND t1.start_date IS NOT NULL", jdbc.calls.get(0).sql());
        assertEquals(List.of(), jdbc.calls.get(0).args());
    }

    @Test
    void emptyAndBlankKeysDoNotProduceSqlInNullOrEmptyQueries() {
        RecordingJdbc jdbc = new RecordingJdbc();
        AnalysisRepository repo = new AnalysisRepository(jdbc);
        assertEquals(List.of(), repo.reportDetails(List.of()));
        assertEquals(List.of(), repo.projects(List.of()));
        assertEquals(List.of(), repo.projects(Arrays.asList(null, "", "   ")));
        assertEquals(List.of(), repo.reportDetails(Arrays.asList(null, "", "   ")));
        assertTrue(jdbc.calls.isEmpty());
    }

    @Test
    void filtersBlankAndDuplicateKeysBeforeBindingButPreservesActualCodes() {
        RecordingJdbc jdbc = new RecordingJdbc();
        AnalysisRepository repo = new AnalysisRepository(jdbc);
        repo.projects(Arrays.asList(null, "", " ", "A", "A", " B "));
        repo.reportDetails(Arrays.asList(null, "", "R1", "R1"));
        assertEquals(2, jdbc.calls.size());
        assertEquals(List.of("A", " B "), jdbc.calls.get(0).args());
        assertEquals(List.of("R1"), jdbc.calls.get(1).args());
    }

    @Test
    void batchQueryFailuresArePropagated() {
        RecordingJdbc jdbc = new RecordingJdbc();
        jdbc.failure = new IllegalStateException("database failed");
        AnalysisRepository repo = new AnalysisRepository(jdbc);
        assertEquals("database failed", assertThrows(IllegalStateException.class,
            () -> repo.reportDetails(List.of("R1"))).getMessage());
        assertEquals("database failed", assertThrows(IllegalStateException.class,
            () -> repo.projects(List.of("P1"))).getMessage());
    }

    private static List<String> ids(String prefix) {
        return new ArrayList<>(IntStream.range(0, 1001).mapToObj(i -> prefix + i).toList());
    }

    private static void assertChunks(RecordingJdbc jdbc, List<String> input, String prefix, String suffix) {
        assertEquals(List.of(500, 500, 1), jdbc.calls.stream().map(c -> c.args().size()).toList());
        assertEquals(input, jdbc.calls.stream().flatMap(c -> c.args().stream()).toList());
        for (Query call : jdbc.calls) {
            String placeholders = String.join(",", java.util.Collections.nCopies(call.args().size(), "?"));
            assertEquals(prefix + placeholders + suffix, call.sql());
        }
    }

    private record Query(String sql, List<Object> args) {
    }

    /** Only the database boundary is replaced; repository SQL and row mapping execute for real. */
    private static final class RecordingJdbc extends JdbcTemplate {
        private final List<Query> calls = new ArrayList<>();
        private List<ResultSet> rows = List.of();
        private RuntimeException failure;

        @Override
        public <T> List<T> query(String sql, RowMapper<T> mapper) {
            return query(sql, mapper, new Object[0]);
        }

        @Override
        public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
            calls.add(new Query(sql, Arrays.asList(args)));
            if (failure != null) {
                throw failure;
            }
            List<T> mapped = new ArrayList<>();
            try {
                for (int i = 0; i < rows.size(); i++) {
                    mapped.add(mapper.mapRow(rows.get(i), i));
                }
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
            return mapped;
        }
    }
}
