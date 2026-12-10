package com.xh.whanalysis.analysis.dto;

import java.util.List;

public record OverviewResponse(
    Meta meta,
    List<String> dates,
    List<Person> persons,
    List<PersonDay> personDays,
    List<ExtraDay> extraDays,
    List<NeverReporter> neverReporter,
    List<ProjectAnomalyPerson> projectAnomalyPersons,
    List<ProjectAnomaly> projectAnomalies,
    List<ProjectSummary> projectSummaries
) {
    public record ProjectSummary(
        String projectCode, String projectName, String specModel, String productType,
        String startDate, String endDate, double totalWorkHours, int times
    ) {
    }

    public record ProjectAnomalyPerson(
        String empNo, String name, String empType, String salType, String status,
        String hire, String leave, int missingProjects, int dateMismatchProjects
    ) {
    }

    public record ProjectAnomaly(
        String empNo, String reportId, String reportDate, String projectCode, String projectName,
        String startDate, String endDate, String kind, String reason
    ) {
    }

    public record Meta(
        String generatedAt,
        String dateStart,
        String dateEnd,
        int totalDates,
        List<String> months,
        int persons,
        int expected,
        int filled,
        Stats stats
    ) {
    }

    public record Stats(
        int rosterPersons,
        int hrRows,
        int transferApplied,
        int badTransfer,
        int noHrMatch,
        int outsideRangeDays,
        int leftPersons,
        int monthlyPersons,
        int hourlyPersons,
        Bucket monthly,
        Bucket hourly,
        int mismatch,
        int monthlyRestDays,
        int holidayDays
    ) {
    }

    public record Bucket(int expected, int filled) {
    }

    public record Person(
        String empNo,
        String name,
        String empType,
        String attName,
        String salType,
        String hire,
        String leave,
        String status,
        int expected,
        int filled,
        int missing,
        int mismatch,
        double expHours,
        double repHours,
        int extra,
        int maxStreak,
        String lastMiss
    ) {
    }

    public record PersonDay(
        String empNo,
        String date,
        String workType,
        double hours,
        int reported,
        double reportHours,
        String salType,
        int reportCount,
        int mismatch
    ) {
    }

    public record ExtraDay(
        String empNo,
        String date,
        String workType,
        double hours,
        double reportHours,
        String salType,
        String kind
    ) {
    }

    public record NeverReporter(
        String empNo,
        String name,
        String empType,
        int expected,
        String salType,
        String status,
        String hire,
        String leave
    ) {
    }
}
