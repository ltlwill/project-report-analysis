package com.xh.whanalysis.analysis;

import com.xh.whanalysis.analysis.dto.OverviewResponse;
import com.xh.whanalysis.analysis.dto.OverviewResponse.Bucket;
import com.xh.whanalysis.analysis.dto.OverviewResponse.ExtraDay;
import com.xh.whanalysis.analysis.dto.OverviewResponse.Meta;
import com.xh.whanalysis.analysis.dto.OverviewResponse.NeverReporter;
import com.xh.whanalysis.analysis.dto.OverviewResponse.Person;
import com.xh.whanalysis.analysis.dto.OverviewResponse.PersonDay;
import com.xh.whanalysis.analysis.dto.OverviewResponse.ProjectAnomaly;
import com.xh.whanalysis.analysis.dto.OverviewResponse.ProjectAnomalyPerson;
import com.xh.whanalysis.analysis.dto.OverviewResponse.ProjectSummary;
import com.xh.whanalysis.analysis.dto.OverviewResponse.Stats;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class AnalysisService {

    private static final Duration CACHE_TTL = Duration.ofSeconds(60);
    /** 在职判定统一口径：与登录一致，以 erp_st_emp_base_info.work_status 为准 */
    private static final String WORK_STATUS_ACTIVE = "在职";
    private static final Pattern LOOSE_DATE =
        Pattern.compile("^(\\d{4})[-/](\\d{1,2})[-/](\\d{1,2})$");
    private static final Set<Integer> VALID_APPROVAL = Set.of(0, 1);

    private final AnalysisRepository repo;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    public AnalysisService(AnalysisRepository repo) {
        this.repo = repo;
    }

    public OverviewResponse overview(String requestStart, String requestEnd, boolean refresh) {
        LocalDate startDate = parseIso(requestStart);
        LocalDate endDate = parseIso(requestEnd);
        if (startDate != null && endDate != null && startDate.isAfter(endDate)) {
            throw new IllegalArgumentException("开始日期不能晚于结束日期");
        }

        String[] range = repo.availableRange();
        String start = startDate != null ? startDate.toString() : range[0];
        String end = endDate != null ? endDate.toString() : range[1];
        if (start == null || end == null || start.compareTo(end) > 0) {
            return empty(start, end);
        }

        String key = start + "|" + end;
        Instant now = Instant.now();
        Cached cached = cache.get(key);
        if (!refresh && cached != null && cached.expiresAt.isAfter(now)) {
            return cached.data;
        }
        OverviewResponse data = compute(start, end);
        cache.put(key, new Cached(now.plus(CACHE_TTL), data));
        return data;
    }

    private OverviewResponse compute(String start, String end) {
        List<String> dates = repo.datesBetween(start, end);
        List<AnalysisRepository.RosterRow> roster = repo.roster();

        Map<String, List<BaseRec>> baseByEmp = new HashMap<>();
        int hrRows = 0;
        int transferApplied = 0;
        int badTransfer = 0;
        for (AnalysisRepository.BaseRow b : repo.baseRows()) {
            hrRows++;
            String entry = normalizeDate(b.entryDate());
            String leave = normalizeDate(b.leaveDate());
            String transferRaw = b.transferDate();
            String transfer = normalizeDate(transferRaw);
            if (transferRaw != null && !transferRaw.isBlank()) {
                if (transfer != null) {
                    transferApplied++;
                } else {
                    badTransfer++;
                }
            }
            BaseRec rec = new BaseRec(
                transfer != null ? transfer : entry,
                entry,
                leave,
                transfer,
                trimToNull(b.empName()),
                trimToNull(b.salaryType()),
                trimToNull(b.empType()),
                trimToNull(b.workStatus()));
            baseByEmp.computeIfAbsent(b.empNo(), k -> new ArrayList<>()).add(rec);
        }
        baseByEmp.values().forEach(list -> list.sort(nullSafeDateComparator()));

        Map<String, List<SalarySeg>> salaryByEmp = new HashMap<>();
        for (AnalysisRepository.SalaryChangeRow s : repo.salaryChanges()) {
            String segStart = normalizeDate(s.startDate());
            if (segStart == null) {
                continue;
            }
            salaryByEmp.computeIfAbsent(s.empNo(), k -> new ArrayList<>())
                .add(new SalarySeg(segStart, normalizeDate(s.endDate()), trimToNull(s.salaryType())));
        }
        salaryByEmp.values().forEach(list -> list.sort(Comparator.comparing(seg -> seg.start)));

        Map<String, String> infoSalaryByEmp = new HashMap<>();
        for (AnalysisRepository.SalaryTypeInfoRow s : repo.salaryTypeInfos()) {
            String type = trimToNull(s.salaryType());
            if (type != null) {
                infoSalaryByEmp.putIfAbsent(s.empNo().trim(), mapSalary(type));
            }
        }

        Map<String, List<RdSeg>> rdByEmp = new HashMap<>();
        for (AnalysisRepository.RdTypeChangeRow t : repo.rdTypeChanges()) {
            String segStart = normalizeDate(t.startDate());
            String type = trimToNull(t.rdType());
            if (segStart == null || type == null) {
                continue;
            }
            rdByEmp.computeIfAbsent(t.empNo(), k -> new ArrayList<>())
                .add(new RdSeg(segStart, normalizeDate(t.endDate()), type));
        }
        rdByEmp.values().forEach(list -> list.sort(Comparator.comparing(seg -> seg.start)));

        Map<String, DayAgg> attendance = new LinkedHashMap<>();
        for (AnalysisRepository.AttendanceRow row : repo.attendance(start, end)) {
            String date = row.date();
            if (date == null) {
                continue;
            }
            String key = row.empNo() + "|" + date;
            DayAgg agg = attendance.get(key);
            if (agg == null) {
                agg = new DayAgg(row.empNo(), date, trimToNull(row.empName()));
                attendance.put(key, agg);
            }
            String type = trimToNull(row.workType());
            if (type != null) {
                agg.types.add(type);
            }
            agg.workHours += decimal(row.workHours());
            agg.totalHours += decimal(row.totalHours());
        }

        Map<String, Double> validHours = new HashMap<>();
        Map<String, Integer> reportCounts = new HashMap<>();
        Set<String> empsWithReports = new HashSet<>();
        Map<String, AnalysisRepository.ReportRow> validReports = new LinkedHashMap<>();
        Map<String, String> latestReportDateByEmp = new HashMap<>();
        List<AnalysisRepository.ReportRow> reports = repo.reports(start, end);
        for (AnalysisRepository.ReportRow row : reports) {
            String date = normalizeDate(row.reportDate());
            if (date == null) {
                continue;
            }
            empsWithReports.add(row.empId());
            if (VALID_APPROVAL.contains(row.approvalStatus())) {
                String key = row.empId() + "|" + date;
                validHours.merge(key, decimal(row.totalWorkHours()), Double::sum);
                reportCounts.merge(key, 1, Integer::sum);
                validReports.put(row.reportId(), row);
                latestReportDateByEmp.merge(row.empId(), date, (a, b) -> a.compareTo(b) >= 0 ? a : b);
            }
        }

        List<ProjectAnomaly> projectAnomalies = projectAnomalies(validReports);
        List<ProjectSummary> projectSummaries = repo.projectSummaries().stream()
            .map(row -> new ProjectSummary(
                row.projectCode(), row.projectName(), row.specModel(), row.productType(),
                row.startDate(), row.endDate(),
                row.totalWorkHours() == null ? 0.0 : round1(row.totalWorkHours().doubleValue()),
                row.times()))
            .sorted(Comparator.comparing(ProjectSummary::startDate,
                    Comparator.nullsLast(Comparator.<String>reverseOrder()))
                .thenComparing(ProjectSummary::projectCode,
                    Comparator.nullsLast(Comparator.<String>naturalOrder())))
            .toList();
        Map<String, int[]> projectCountsByEmp = new HashMap<>();
        for (ProjectAnomaly anomaly : projectAnomalies) {
            int[] counts = projectCountsByEmp.computeIfAbsent(anomaly.empNo(), k -> new int[2]);
            counts["项目不存在".equals(anomaly.kind()) ? 0 : 1]++;
        }

        Map<String, List<DayAgg>> daysByEmp = new HashMap<>();
        attendance.values().forEach(agg ->
            daysByEmp.computeIfAbsent(agg.empNo, k -> new ArrayList<>()).add(agg));
        daysByEmp.values().forEach(list -> list.sort(Comparator.comparing(agg -> agg.date)));

        int noHrMatch = 0;
        int outsideRangeDays = 0;
        int monthlyRestDays = 0;
        int holidayDays = 0;
        int leftPersons = 0;
        int monthlyPersons = 0;
        int hourlyPersons = 0;
        int monthlyExpected = 0;
        int monthlyFilled = 0;
        int hourlyExpected = 0;
        int hourlyFilled = 0;
        int mismatchTotal = 0;

        List<Person> persons = new ArrayList<>();
        List<PersonDay> personDays = new ArrayList<>();
        List<ExtraDay> extraDays = new ArrayList<>();
        List<NeverReporter> neverReporter = new ArrayList<>();
        List<ProjectAnomalyPerson> projectAnomalyPersons = new ArrayList<>();

        for (AnalysisRepository.RosterRow member : roster) {
            String empNo = member.empNo();
            List<BaseRec> recs = baseByEmp.getOrDefault(empNo, List.of());
            if (recs.isEmpty()) {
                noHrMatch++;
            }
            List<DayAgg> days = daysByEmp.getOrDefault(empNo, List.of());
            boolean hasReports = empsWithReports.contains(empNo);

            String lastDay = days.isEmpty() ? null : days.get(days.size() - 1).date;
            PersonMetadata metadata = personMetadata(empNo, lastDay, recs, salaryByEmp, infoSalaryByEmp);
            BaseRec effective = metadata.effective;
            String status = metadata.status;
            String infoSalary = metadata.infoSalary;
            String personSal = metadata.salary;

            // 项目异常独立于考勤/研发及工时人员筛选；原工时元数据仍使用原来的 lastDay。
            int[] projectCounts = projectCountsByEmp.get(empNo);
            if (projectCounts != null) {
                PersonMetadata projectMetadata = lastDay != null ? metadata
                    : personMetadata(empNo, latestReportDateByEmp.get(empNo), recs, salaryByEmp, infoSalaryByEmp);
                BaseRec projectEffective = projectMetadata.effective;
                String projectName = firstNonBlank(
                    projectEffective != null ? projectEffective.name : null,
                    member.name(), days.isEmpty() ? null : days.get(0).empName);
                String projectEmpType = projectEffective != null ? projectEffective.empType
                    : (recs.isEmpty() ? "" : recs.get(0).empType);
                String projectHire = projectEffective != null
                    ? (projectEffective.transfer != null ? projectEffective.transfer : projectEffective.entry) : null;
                projectAnomalyPersons.add(new ProjectAnomalyPerson(
                    empNo, projectName, nullToEmpty(projectEmpType), projectMetadata.salary, projectMetadata.status,
                    projectHire, projectEffective != null ? projectEffective.leave : null,
                    projectCounts[0], projectCounts[1]));
            }

            int expected = 0;
            int filled = 0;
            int mismatchDays = 0;
            int extra = 0;
            double expHours = 0;
            double repHours = 0;
            int maxStreak = 0;
            int streak = 0;
            String lastMiss = null;
            int localOutside = 0;
            int localRest = 0;
            int localHoliday = 0;
            int localMonthlyExpected = 0;
            int localMonthlyFilled = 0;
            int localHourlyExpected = 0;
            int localHourlyFilled = 0;
            List<PersonDay> localDays = new ArrayList<>();
            List<ExtraDay> localExtras = new ArrayList<>();

            for (DayAgg day : days) {
                String sal = salaryAt(empNo, day.date, recs, salaryByEmp, infoSalary);
                String rdType = rdTypeAt(empNo, day.date, rdByEmp);
                double hours = "时薪".equals(sal) ? day.totalHours : day.workHours;
                boolean hourly = "时薪".equals(sal);
                String key = empNo + "|" + day.date;
                int reportCount = reportCounts.getOrDefault(key, 0);
                boolean reported = reportCount > 0;
                double reportHours = validHours.getOrDefault(key, 0.0);

                if (!recs.isEmpty() && recordAt(recs, day.date) == null && day.totalHours > 0) {
                    localOutside++;
                }
                if (day.totalHours > 0 && contains(day.types, "休息") && !hourly) {
                    localRest++;
                }
                if (day.totalHours > 0 && contains(day.types, "节日")) {
                    localHoliday++;
                }

                if (isExpected(day, hours, recs, rdType)) {
                    expected++;
                    expHours += hours;
                    if (hourly) {
                        localHourlyExpected++;
                    } else {
                        localMonthlyExpected++;
                    }
                    boolean mismatch = false;
                    if (reported) {
                        filled++;
                        repHours += reportHours;
                        mismatch = reportCount > 1 || Math.abs(reportHours - hours) > 0.001;
                        if (mismatch) {
                            mismatchDays++;
                        }
                        if (hourly) {
                            localHourlyFilled++;
                        } else {
                            localMonthlyFilled++;
                        }
                    }
                    localDays.add(new PersonDay(
                        empNo, day.date, String.join("/", day.types), round1(hours),
                        reported ? 1 : 0, reported ? round1(reportHours) : 0, sal,
                        reportCount, mismatch ? 1 : 0));
                    if (!reported) {
                        streak++;
                        lastMiss = day.date;
                        maxStreak = Math.max(maxStreak, streak);
                    } else {
                        streak = 0;
                    }
                } else if (reported) {
                    extra++;
                    localExtras.add(new ExtraDay(
                        empNo, day.date, String.join("/", day.types), round1(hours),
                        round1(reportHours), sal,
                        "非研发".equals(rdType) ? "非研发" : "无需填报"));
                }
            }

            if (expected == 0 && localExtras.isEmpty()) {
                continue;
            }

            String name = firstNonBlank(
                effective != null ? effective.name : null,
                member.name(),
                days.isEmpty() ? null : days.get(0).empName);
            String empType = effective != null ? effective.empType : (recs.isEmpty() ? "" : recs.get(0).empType);
            String hire = effective != null ? (effective.transfer != null ? effective.transfer : effective.entry) : null;
            String leave = effective != null ? effective.leave : null;

            if (!hasReports) {
                neverReporter.add(new NeverReporter(
                    empNo, name, nullToEmpty(empType), expected, personSal, status, hire, leave));
                continue;
            }

            personDays.addAll(localDays);
            extraDays.addAll(localExtras);
            outsideRangeDays += localOutside;
            monthlyRestDays += localRest;
            holidayDays += localHoliday;
            monthlyExpected += localMonthlyExpected;
            monthlyFilled += localMonthlyFilled;
            hourlyExpected += localHourlyExpected;
            hourlyFilled += localHourlyFilled;
            mismatchTotal += mismatchDays;

            if (expected > 0) {
                if ("已离职".equals(status)) {
                    leftPersons++;
                }
                if ("时薪".equals(personSal)) {
                    hourlyPersons++;
                } else {
                    monthlyPersons++;
                }
            }

            persons.add(new Person(
                empNo, name, nullToEmpty(empType), days.get(0).empName,
                personSal,
                hire,
                leave,
                status,
                expected, filled, expected - filled, mismatchDays,
                round1(expHours), round1(repHours), extra, maxStreak, lastMiss));
        }

        persons.sort(Comparator.comparingInt(Person::missing).reversed()
            .thenComparing(Comparator.comparingInt(Person::expected).reversed()));
        neverReporter.sort(Comparator.comparingInt(NeverReporter::expected).reversed());

        int filledTotal = personDays.stream().mapToInt(PersonDay::reported).sum();
        Stats finalStats = new Stats(
            roster.size(), hrRows, transferApplied, badTransfer, noHrMatch,
            outsideRangeDays, leftPersons, monthlyPersons, hourlyPersons,
            new Bucket(monthlyExpected, monthlyFilled), new Bucket(hourlyExpected, hourlyFilled),
            mismatchTotal, monthlyRestDays, holidayDays);

        Meta meta = new Meta(
            Instant.now().toString(), start, end, dates.size(), repo.availableMonths(),
            persons.size(), personDays.size(), filledTotal, finalStats);

        return new OverviewResponse(meta, dates, persons, personDays, extraDays, neverReporter,
            projectAnomalyPersons, projectAnomalies, projectSummaries);
    }

    private List<ProjectAnomaly> projectAnomalies(Map<String, AnalysisRepository.ReportRow> reports) {
        if (reports.isEmpty()) {
            return List.of();
        }
        Map<ReportProjectKey, AnalysisRepository.ReportDetailRow> details = new LinkedHashMap<>();
        Set<String> codes = new LinkedHashSet<>();
        for (AnalysisRepository.ReportDetailRow detail : repo.reportDetails(new ArrayList<>(reports.keySet()))) {
            if (!reports.containsKey(detail.reportId())) {
                continue;
            }
            details.putIfAbsent(new ReportProjectKey(detail.reportId(), detail.projectCode()), detail);
            if (detail.projectCode() != null && !detail.projectCode().isBlank()) {
                codes.add(detail.projectCode());
            }
        }
        Map<String, AnalysisRepository.ProjectRow> projects = new HashMap<>();
        if (!codes.isEmpty()) {
            for (AnalysisRepository.ProjectRow project : repo.projects(new ArrayList<>(codes))) {
                projects.putIfAbsent(project.projectCode(), project);
            }
        }
        List<ProjectAnomaly> anomalies = new ArrayList<>();
        for (AnalysisRepository.ReportDetailRow detail : details.values()) {
            AnalysisRepository.ReportRow report = reports.get(detail.reportId());
            String reportDate = normalizeDate(report.reportDate());
            AnalysisRepository.ProjectRow project = detail.projectCode() == null || detail.projectCode().isBlank()
                ? null : projects.get(detail.projectCode());
            String projectStart = project != null ? normalizeDate(project.startDate()) : null;
            String projectEnd = project != null ? normalizeDate(project.endDate()) : null;
            String kind;
            String reason;
            if (project == null) {
                kind = "项目不存在";
                reason = "项目不存在";
            } else {
                kind = "项目日期不匹配";
                if (projectStart == null) {
                    reason = "开始日期缺失";
                } else if (reportDate.compareTo(projectStart) < 0) {
                    reason = "填报日期早于项目开始日期";
                } else if (projectEnd != null && reportDate.compareTo(projectEnd) > 0) {
                    reason = "填报日期晚于项目结束日期";
                } else {
                    continue;
                }
            }
            anomalies.add(new ProjectAnomaly(
                report.empId(), report.reportId(), reportDate, detail.projectCode(),
                firstNonBlank(project != null ? project.projectName() : null, detail.projectName()),
                projectStart, projectEnd, kind, reason));
        }
        return anomalies;
    }

    private static PersonMetadata personMetadata(String empNo, String day, List<BaseRec> recs,
        Map<String, List<SalarySeg>> salaryByEmp, Map<String, String> infoSalaryByEmp) {
        BaseRec effective = day != null ? recordAt(recs, day) : null;
        if (effective == null && !recs.isEmpty()) {
            effective = recs.get(recs.size() - 1);
        }
        Boolean activeFlag = currentActiveStatus(recs);
        String status = recs.isEmpty()
            ? "未匹配"
            : (activeFlag != null
                ? (activeFlag ? "在职" : "已离职")
                : (effective == null || effective.leave != null ? "已离职" : "在职"));
        String infoSalary = "已离职".equals(status) ? infoSalaryByEmp.get(empNo) : null;
        String salary = day != null
            ? salaryAt(empNo, day, recs, salaryByEmp, infoSalary)
            : (infoSalary != null
                ? infoSalary
                : (effective != null ? mapSalary(effective.salaryType) : "月薪"));
        return new PersonMetadata(effective, status, infoSalary, salary);
    }

    private static boolean isExpected(DayAgg day, double hours, List<BaseRec> recs, String rdType) {
        if ("非研发".equals(rdType)) {
            return false;
        }
        if (!(hours > 0)) {
            return false;
        }
        if (contains(day.types, "节日")) {
            return false;
        }
        if (!recs.isEmpty() && recordAt(recs, day.date) == null) {
            return false;
        }
        return true;
    }

    private static BaseRec recordAt(List<BaseRec> recs, String date) {
        BaseRec hit = null;
        for (BaseRec rec : recs) {
            if (rec.start != null && rec.start.compareTo(date) <= 0
                && (rec.leave == null || date.compareTo(rec.leave) <= 0)) {
                hit = rec;
            }
        }
        return hit;
    }

    /**
     * 当前在职状态：任一记录 work_status 为「在职」即在职；仅有非空且非在职状态则视为离职；
     * 状态全部缺失时返回 null，由离职日期兜底推导。
     */
    private static Boolean currentActiveStatus(List<BaseRec> recs) {
        Boolean result = null;
        for (BaseRec rec : recs) {
            String status = trimToNull(rec.workStatus);
            if (status == null) {
                continue;
            }
            if (WORK_STATUS_ACTIVE.equals(status)) {
                return Boolean.TRUE;
            }
            result = Boolean.FALSE;
        }
        return result;
    }

    private static String salaryAt(String empNo, String date, List<BaseRec> recs,
        Map<String, List<SalarySeg>> salaryByEmp, String infoSalary) {
        SalarySeg hit = null;
        for (SalarySeg seg : salaryByEmp.getOrDefault(empNo, List.of())) {
            if (seg.start.compareTo(date) <= 0 && (seg.end == null || date.compareTo(seg.end) <= 0)) {
                hit = seg;
            }
        }
        if (hit != null) {
            return mapSalary(hit.salaryType);
        }
        if (infoSalary != null) {
            return infoSalary;
        }
        BaseRec rec = recordAt(recs, date);
        return rec != null ? mapSalary(rec.salaryType) : "月薪";
    }

    private static String rdTypeAt(String empNo, String date, Map<String, List<RdSeg>> rdByEmp) {
        String hit = null;
        for (RdSeg seg : rdByEmp.getOrDefault(empNo, List.of())) {
            if (seg.start.compareTo(date) <= 0 && (seg.end == null || date.compareTo(seg.end) <= 0)) {
                hit = seg.rdType;
            }
        }
        return hit;
    }

    private static String mapSalary(String value) {
        String trimmed = trimToNull(value);
        return "时薪".equals(trimmed) || "计时".equals(trimmed) ? "时薪" : "月薪";
    }

    private static boolean contains(Set<String> types, String keyword) {
        for (String type : types) {
            if (type.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private static double decimal(java.math.BigDecimal value) {
        return value == null ? 0.0 : value.doubleValue();
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private static Comparator<BaseRec> nullSafeDateComparator() {
        return Comparator.comparing(rec -> rec.start == null ? "" : rec.start);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    static String normalizeDate(String value) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            return null;
        }
        Matcher matcher = LOOSE_DATE.matcher(trimmed);
        if (!matcher.matches()) {
            return null;
        }
        try {
            return LocalDate.of(
                Integer.parseInt(matcher.group(1)),
                Integer.parseInt(matcher.group(2)),
                Integer.parseInt(matcher.group(3))).toString();
        } catch (java.time.DateTimeException e) {
            return null;
        }
    }

    private static LocalDate parseIso(String value) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            return null;
        }
        try {
            return LocalDate.parse(trimmed);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("日期格式应为 yyyy-MM-dd");
        }
    }

    private OverviewResponse empty(String start, String end) {
        Stats stats = new Stats(0, 0, 0, 0, 0, 0, 0, 0, 0,
            new Bucket(0, 0), new Bucket(0, 0), 0, 0, 0);
        Meta meta = new Meta(Instant.now().toString(), start, end, 0, repo.availableMonths(), 0, 0, 0, stats);
        return new OverviewResponse(meta, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
            List.of(), List.of());
    }

    private record Cached(Instant expiresAt, OverviewResponse data) {
    }

    private record ReportProjectKey(String reportId, String projectCode) {
    }

    private record PersonMetadata(BaseRec effective, String status, String infoSalary, String salary) {
    }

    private record BaseRec(
        String start,
        String entry,
        String leave,
        String transfer,
        String name,
        String salaryType,
        String empType,
        String workStatus
    ) {
    }

    private record SalarySeg(String start, String end, String salaryType) {
    }

    private record RdSeg(String start, String end, String rdType) {
    }

    private static final class DayAgg {
        private final String empNo;
        private final String date;
        private final String empName;
        private final Set<String> types = new LinkedHashSet<>();
        private double workHours;
        private double totalHours;

        private DayAgg(String empNo, String date, String empName) {
            this.empNo = empNo;
            this.date = date;
            this.empName = empName;
        }
    }
}
