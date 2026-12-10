package com.xh.whanalysis.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.xh.whanalysis.analysis.AnalysisRepository.AttendanceRow;
import com.xh.whanalysis.analysis.AnalysisRepository.BaseRow;
import com.xh.whanalysis.analysis.AnalysisRepository.ProjectRow;
import com.xh.whanalysis.analysis.AnalysisRepository.ProjectSummaryRow;
import com.xh.whanalysis.analysis.AnalysisRepository.RdTypeChangeRow;
import com.xh.whanalysis.analysis.AnalysisRepository.ReportDetailRow;
import com.xh.whanalysis.analysis.AnalysisRepository.ReportRow;
import com.xh.whanalysis.analysis.AnalysisRepository.RosterRow;
import com.xh.whanalysis.analysis.AnalysisRepository.SalaryChangeRow;
import com.xh.whanalysis.analysis.AnalysisRepository.SalaryTypeInfoRow;
import com.xh.whanalysis.analysis.dto.OverviewResponse;
import com.xh.whanalysis.analysis.dto.OverviewResponse.Bucket;
import com.xh.whanalysis.analysis.dto.OverviewResponse.Person;
import com.xh.whanalysis.analysis.dto.OverviewResponse.PersonDay;
import com.xh.whanalysis.analysis.dto.OverviewResponse.ProjectAnomaly;
import com.xh.whanalysis.analysis.dto.OverviewResponse.ProjectAnomalyPerson;
import com.xh.whanalysis.analysis.dto.OverviewResponse.ProjectSummary;
import com.xh.whanalysis.analysis.dto.OverviewResponse.Stats;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class AnalysisServiceTest {
    private static final String START = "2026-08-01";
    private static final String END = "2026-08-31";
    private static final String DAY = "2026-08-15";

    @Test
    void classifiesMissingAndDateReasonsWithInclusiveBoundariesAndNameFallback() {
        AnalysisRepository repo = repository("E1");
        when(repo.reports(START, END)).thenReturn(List.of(report("9007199254740993", "E1", "2026/8/15", null, 0)));
        when(repo.reportDetails(List.of("9007199254740993"))).thenReturn(List.of(
            detail("9007199254740993", "M", "不存在的明细名"),
            detail("9007199254740993", "N", "明细N"),
            detail("9007199254740993", "B", "明细B"),
            detail("9007199254740993", "A", "明细A"),
            detail("9007199254740993", "F", "兜底名称"),
            detail("9007199254740993", "EQ", "两端相等"),
            detail("9007199254740993", "OPEN", "无结束"),
            detail("9007199254740993", "INSIDE", "范围内")));
        when(repo.projects(List.of("M", "N", "B", "A", "F", "EQ", "OPEN", "INSIDE"))).thenReturn(List.of(
            new ProjectRow("N", "主表N", null, "2026-08-14"),
            new ProjectRow("B", "主表B", "2026-08-16", null),
            new ProjectRow("A", "主表A", "2026-08-01", "2026-08-14"),
            new ProjectRow("F", "  ", "2026-08-16", null),
            new ProjectRow("EQ", "主表EQ", DAY, DAY),
            new ProjectRow("OPEN", "主表OPEN", "2026-08-01", null),
            new ProjectRow("INSIDE", "主表INSIDE", "2026-08-01", END)));

        OverviewResponse result = overview(repo);

        assertEquals(List.of(
            anomaly("E1", "9007199254740993", "M", "不存在的明细名", null, null, "项目不存在", "项目不存在"),
            anomaly("E1", "9007199254740993", "N", "主表N", null, "2026-08-14", "项目日期不匹配", "开始日期缺失"),
            anomaly("E1", "9007199254740993", "B", "主表B", "2026-08-16", null, "项目日期不匹配", "填报日期早于项目开始日期"),
            anomaly("E1", "9007199254740993", "A", "主表A", "2026-08-01", "2026-08-14", "项目日期不匹配", "填报日期晚于项目结束日期"),
            anomaly("E1", "9007199254740993", "F", "兜底名称", "2026-08-16", null, "项目日期不匹配", "填报日期早于项目开始日期")),
            result.projectAnomalies());
        assertEquals(List.of(new ProjectAnomalyPerson("E1", "名单E1", "", "月薪", "未匹配", null, null, 1, 4)),
            result.projectAnomalyPersons());
        assertTrue(result.persons().isEmpty());
        assertEquals(0, result.meta().persons());
        assertCountsMatchDetails(result);
    }

    @Test
    void deduplicatesOnlyWithinReportAndPreservesExistingHourResults() {
        AnalysisRepository repo = repository("E1");
        when(repo.baseRows()).thenReturn(List.of(base("E1", "人事姓名", "月薪", "研发", "2026-01-01", null, "在职")));
        when(repo.attendance(START, END)).thenReturn(List.of(attendance("E1", DAY, "8")));
        when(repo.reports(START, END)).thenReturn(List.of(
            report("R1", "E1", DAY, "3", 0), report("R2", "E1", DAY, "5", 1)));
        when(repo.reportDetails(List.of("R1", "R2"))).thenReturn(List.of(
            detail("R1", "M", "明细项目"), detail("R1", "M", "重复明细"), detail("R2", "M", "明细项目")));

        OverviewResponse result = overview(repo);

        assertEquals(2, result.projectAnomalies().size());
        assertEquals(List.of("R1", "R2"), result.projectAnomalies().stream().map(ProjectAnomaly::reportId).toList());
        assertEquals(2, result.projectAnomalyPersons().get(0).missingProjects());
        assertEquals(List.of(new Person("E1", "人事姓名", "研发", "考勤E1", "月薪", "2026-01-01", null,
            "在职", 1, 1, 0, 1, 8.0, 8.0, 0, 0, null)), result.persons());
        assertEquals(List.of(new PersonDay("E1", DAY, "工作日", 8.0, 1, 8.0, "月薪", 2, 1)), result.personDays());
        assertEquals(new Stats(1, 1, 0, 0, 0, 0, 0, 1, 0, new Bucket(1, 1), new Bucket(0, 0), 1, 0, 0),
            result.meta().stats());
        assertEquals(1, result.meta().persons());
        assertEquals(1, result.meta().expected());
        assertEquals(1, result.meta().filled());
        assertTrue(result.extraDays().isEmpty());
        assertTrue(result.neverReporter().isEmpty());
        verify(repo, times(1)).reports(START, END);
        assertCountsMatchDetails(result);
    }

    @Test
    void excludesRejectedAndInvalidDateReportsButKeepsZeroAndNullHours() {
        AnalysisRepository repo = repository("E1");
        when(repo.reports(START, END)).thenReturn(List.of(
            report("ZERO", "E1", DAY, "0", 0), report("NULL", "E1", DAY, null, 1),
            report("REJECTED", "E1", DAY, "8", 2), report("BADDATE", "E1", "not-a-date", "8", 1)));
        when(repo.reportDetails(List.of("ZERO", "NULL"))).thenReturn(List.of(
            detail("ZERO", "M", "明细"), detail("NULL", "M", "明细")));

        OverviewResponse result = overview(repo);

        assertEquals(List.of("ZERO", "NULL"), result.projectAnomalies().stream().map(ProjectAnomaly::reportId).toList());
        verify(repo).reportDetails(List.of("ZERO", "NULL"));
        assertCountsMatchDetails(result);
    }

    @Test
    void treatsNullEmptyAndWhitespaceCodesAsMissingWithoutQueryingProjects() {
        AnalysisRepository repo = repository("E1");
        when(repo.reports(START, END)).thenReturn(List.of(
            report("R1", "E1", DAY, "0", 0), report("R2", "E1", DAY, null, 1), report("R3", "E1", DAY, "0", 1)));
        when(repo.reportDetails(List.of("R1", "R2", "R3"))).thenReturn(List.of(
            detail("R1", null, "空值编码"), detail("R2", "", "空编码"), detail("R3", "   ", "空白编码")));

        OverviewResponse result = overview(repo);

        assertEquals(3, result.projectAnomalies().size());
        assertTrue(result.projectAnomalies().stream().allMatch(a -> "项目不存在".equals(a.kind()) && "项目不存在".equals(a.reason())));
        verify(repo, never()).projects(anyList());
        assertCountsMatchDetails(result);
    }

    @Test
    void includesNonResearchAndNoAttendancePeopleWithoutIncreasingHourPopulation() {
        AnalysisRepository repo = repository("NONRD", "NOATT", "NORMAL");
        when(repo.baseRows()).thenReturn(List.of(base("NONRD", "非研发人员", "月薪", "非研发", "2026-01-01", null, "在职")));
        when(repo.attendance(START, END)).thenReturn(List.of(attendance("NONRD", DAY, "8")));
        when(repo.rdTypeChanges()).thenReturn(List.of(new RdTypeChangeRow("NONRD", "非研发", "2026-01-01", null)));
        when(repo.reports(START, END)).thenReturn(List.of(
            report("R1", "NONRD", DAY, "8", 0), report("R2", "NOATT", DAY, "8", 1), report("R3", "NORMAL", DAY, "8", 1)));
        when(repo.reportDetails(List.of("R1", "R2", "R3"))).thenReturn(List.of(
            detail("R1", "M", "缺失"), detail("R2", "M", "缺失"), detail("R3", "OK", "正常")));
        when(repo.projects(List.of("M", "OK"))).thenReturn(List.of(new ProjectRow("OK", "正常", DAY, null)));

        OverviewResponse result = overview(repo);

        assertEquals(List.of("NONRD", "NOATT"), result.projectAnomalyPersons().stream().map(ProjectAnomalyPerson::empNo).toList());
        assertEquals(1, result.meta().persons());
        assertEquals(3, result.meta().stats().rosterPersons());
        assertEquals(0, result.meta().expected());
        assertEquals(0, result.meta().stats().monthlyPersons());
        assertEquals("非研发", result.extraDays().get(0).kind());
        assertCountsMatchDetails(result);
    }

    @Test
    void usesLatestValidReportForNoAttendanceMetadataAndRetainsSalaryPrecedence() {
        AnalysisRepository repo = repository("LEFT", "CHANGED", "UNMATCHED", "CURRENT", "HISTORY");
        when(repo.baseRows()).thenReturn(List.of(
            base("LEFT", "离职人员", "月薪", "全职", "2026-01-01", "2026-08-30", "离职"),
            base("CHANGED", "变更人员", "月薪", "全职", "2026-01-01", "2026-08-30", "离职"),
            base("CURRENT", "在职人员", "月薪", "全职", "2026-01-01", null, "在职"),
            base("HISTORY", "历史人员", "计时", "历史类型", "2026-01-01", "2026-08-15", null),
            base("HISTORY", "后来姓名", "月薪", "后来类型", "2026-08-16", null, null)));
        when(repo.salaryTypeInfos()).thenReturn(List.of(
            new SalaryTypeInfoRow("LEFT", "计时"), new SalaryTypeInfoRow("CHANGED", "计时"),
            new SalaryTypeInfoRow("CURRENT", "计时")));
        when(repo.salaryChanges()).thenReturn(List.of(
            new SalaryChangeRow("CHANGED", "计时", "2026-08-01", "2026-08-10"),
            new SalaryChangeRow("CHANGED", "月薪", "2026-08-11", "2026-08-20"),
            new SalaryChangeRow("CHANGED", "计时", "2026-08-21", null)));
        when(repo.reports(START, END)).thenReturn(List.of(
            report("R1", "LEFT", DAY, "0", 0), report("R2", "CHANGED", DAY, "0", 1),
            report("OLD", "CHANGED", "2026-08-05", "0", 1),
            report("REJECTED", "CHANGED", "2026-08-25", "0", 2),
            report("R3", "UNMATCHED", DAY, "0", 1), report("R4", "CURRENT", DAY, "0", 1),
            report("R5", "HISTORY", DAY, "0", 1)));
        when(repo.reportDetails(List.of("R1", "R2", "OLD", "R3", "R4", "R5"))).thenReturn(List.of(
            detail("R1", "M", "缺失"), detail("R2", "M", "缺失"), detail("R3", "M", "缺失"),
            detail("R4", "M", "缺失"), detail("R5", "M", "缺失")));

        OverviewResponse result = overview(repo);

        assertEquals(List.of(
            new ProjectAnomalyPerson("LEFT", "离职人员", "全职", "时薪", "已离职", "2026-01-01", "2026-08-30", 1, 0),
            new ProjectAnomalyPerson("CHANGED", "变更人员", "全职", "月薪", "已离职", "2026-01-01", "2026-08-30", 1, 0),
            new ProjectAnomalyPerson("UNMATCHED", "名单UNMATCHED", "", "月薪", "未匹配", null, null, 1, 0),
            new ProjectAnomalyPerson("CURRENT", "在职人员", "全职", "月薪", "在职", "2026-01-01", null, 1, 0),
            new ProjectAnomalyPerson("HISTORY", "历史人员", "历史类型", "时薪", "已离职", "2026-01-01", "2026-08-15", 1, 0)),
            result.projectAnomalyPersons());
        assertTrue(result.persons().isEmpty());
        assertEquals(0, result.meta().persons());
        assertCountsMatchDetails(result);
    }

    @Test
    void attendanceMetadataUsesLastAttendanceRatherThanLaterReportDate() {
        AnalysisRepository repo = repository("E1");
        when(repo.baseRows()).thenReturn(List.of(base("E1", "员工", "月薪", "全职", "2026-01-01", null, "在职")));
        when(repo.attendance(START, END)).thenReturn(List.of(attendance("E1", "2026-08-05", "8")));
        when(repo.salaryChanges()).thenReturn(List.of(new SalaryChangeRow("E1", "计时", "2026-08-10", null)));
        when(repo.reports(START, END)).thenReturn(List.of(report("R1", "E1", DAY, "0", 1)));
        when(repo.reportDetails(List.of("R1"))).thenReturn(List.of(detail("R1", "M", "缺失")));

        OverviewResponse result = overview(repo);

        assertEquals(List.of(new ProjectAnomalyPerson("E1", "员工", "全职", "月薪", "在职", "2026-01-01", null, 1, 0)),
            result.projectAnomalyPersons());
        assertEquals("月薪", result.persons().get(0).salType());
        assertEquals(1, result.persons().get(0).missing());
    }

    @Test
    void mapsProjectSummariesWithNullHoursAsZeroAndSortsByStartDateDescending() {
        AnalysisRepository repo = repository("E1");
        when(repo.projectSummaries()).thenReturn(List.of(
            new ProjectSummaryRow("P1", "项目一", "M1", "类型A", "2026-01-01", "2026-06-30", new BigDecimal("12.34"), 7),
            new ProjectSummaryRow("P2", "项目二", "M2", null, "2026-03-01", null, null, 0),
            new ProjectSummaryRow("P3", "项目三", null, "类型B", "2026-02-01", "2026-02-28", new BigDecimal("0"), 2)));

        OverviewResponse result = overview(repo);

        assertEquals(List.of(
            new ProjectSummary("P2", "项目二", "M2", null, "2026-03-01", null, 0.0, 0),
            new ProjectSummary("P3", "项目三", null, "类型B", "2026-02-01", "2026-02-28", 0.0, 2),
            new ProjectSummary("P1", "项目一", "M1", "类型A", "2026-01-01", "2026-06-30", 12.3, 7)),
            result.projectSummaries());
        verify(repo, times(1)).projectSummaries();
    }

    @Test
    void returnsEmptyArraysAndSkipsProjectQueriesWithoutEligibleReports() {
        AnalysisRepository repo = repository("E1");
        when(repo.reports(START, END)).thenReturn(List.of(report("R1", "E1", DAY, "8", 2)));
        OverviewResponse result = overview(repo);
        assertEquals(List.of(), result.projectAnomalies());
        assertEquals(List.of(), result.projectAnomalyPersons());
        verify(repo, never()).reportDetails(anyList());
        verify(repo, never()).projects(anyList());

        when(repo.availableRange()).thenReturn(new String[] {null, null});
        OverviewResponse empty = new AnalysisService(repo).overview(null, null, false);
        assertEquals(List.of(), empty.projectAnomalies());
        assertEquals(List.of(), empty.projectAnomalyPersons());
        assertEquals(List.of(), empty.projectSummaries());
    }

    @Test
    void propagatesDetailAndProjectFailuresInsteadOfCachingEmptySuccess() {
        AnalysisRepository repo = repository("E1");
        when(repo.reports(START, END)).thenReturn(List.of(report("R1", "E1", DAY, "0", 1)));
        when(repo.reportDetails(List.of("R1"))).thenThrow(new IllegalStateException("detail failed"));
        AnalysisService service = new AnalysisService(repo);
        assertEquals("detail failed", assertThrows(IllegalStateException.class,
            () -> service.overview(START, END, false)).getMessage());

        doReturn(List.of(detail("R1", "M", "缺失"))).when(repo).reportDetails(List.of("R1"));
        when(repo.projects(List.of("M"))).thenThrow(new IllegalStateException("project failed"));
        assertEquals("project failed", assertThrows(IllegalStateException.class,
            () -> service.overview(START, END, false)).getMessage());
    }

    @Test
    void reusesOverviewCacheAndRefreshReloadsReportsOnlyOncePerComputation() {
        AnalysisRepository repo = repository("E1");
        when(repo.reports(START, END)).thenReturn(List.of(report("R1", "E1", DAY, "0", 1)));
        when(repo.reportDetails(List.of("R1"))).thenReturn(List.of(detail("R1", "M", "缺失")));
        AnalysisService service = new AnalysisService(repo);
        OverviewResponse initial = service.overview(START, END, false);
        assertEquals(1, initial.projectAnomalies().size());
        assertTrue(initial == service.overview(START, END, false));
        verify(repo, times(1)).reports(START, END);
        verify(repo, times(1)).reportDetails(List.of("R1"));
        verify(repo, times(1)).projectSummaries();
        service.overview(START, END, true);
        verify(repo, times(2)).reports(START, END);
        verify(repo, times(2)).reportDetails(List.of("R1"));
        verify(repo, times(2)).projectSummaries();
    }

    private static AnalysisRepository repository(String... employees) {
        AnalysisRepository repo = mock(AnalysisRepository.class);
        when(repo.availableRange()).thenReturn(new String[] {START, END});
        when(repo.datesBetween(START, END)).thenReturn(List.of(DAY));
        when(repo.availableMonths()).thenReturn(List.of("2026-08"));
        when(repo.roster()).thenReturn(Arrays.stream(employees).map(e -> new RosterRow(e, "名单" + e)).toList());
        when(repo.baseRows()).thenReturn(List.of());
        when(repo.salaryChanges()).thenReturn(List.of());
        when(repo.salaryTypeInfos()).thenReturn(List.of());
        when(repo.rdTypeChanges()).thenReturn(List.of());
        when(repo.attendance(START, END)).thenReturn(List.of());
        when(repo.reports(START, END)).thenReturn(List.of());
        when(repo.projectSummaries()).thenReturn(List.of());
        return repo;
    }

    private static OverviewResponse overview(AnalysisRepository repo) {
        return new AnalysisService(repo).overview(START, END, false);
    }

    private static ReportRow report(String id, String emp, String date, String hours, int approval) {
        return new ReportRow(id, emp, "报告" + emp, date, hours == null ? null : new BigDecimal(hours), approval);
    }

    private static ReportDetailRow detail(String id, String code, String name) {
        return new ReportDetailRow(id, code, name);
    }

    private static BaseRow base(String emp, String name, String salary, String type, String entry, String leave, String status) {
        return new BaseRow(emp, name, salary, type, entry, leave, null, status);
    }

    private static AttendanceRow attendance(String emp, String date, String hours) {
        return new AttendanceRow(date, emp, "考勤" + emp, "工作日", new BigDecimal(hours), new BigDecimal(hours));
    }

    private static ProjectAnomaly anomaly(String emp, String report, String code, String name,
        String start, String end, String kind, String reason) {
        return new ProjectAnomaly(emp, report, DAY, code, name, start, end, kind, reason);
    }

    private static void assertCountsMatchDetails(OverviewResponse result) {
        int missing = result.projectAnomalyPersons().stream().mapToInt(ProjectAnomalyPerson::missingProjects).sum();
        int dates = result.projectAnomalyPersons().stream().mapToInt(ProjectAnomalyPerson::dateMismatchProjects).sum();
        assertEquals(result.projectAnomalies().size(), missing + dates);
        for (ProjectAnomalyPerson person : result.projectAnomalyPersons()) {
            assertEquals((long) person.missingProjects(), result.projectAnomalies().stream()
                .filter(a -> a.empNo().equals(person.empNo()) && "项目不存在".equals(a.kind())).count());
            assertEquals((long) person.dateMismatchProjects(), result.projectAnomalies().stream()
                .filter(a -> a.empNo().equals(person.empNo()) && "项目日期不匹配".equals(a.kind())).count());
        }
    }
}
