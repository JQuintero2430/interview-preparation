package dev.interview.javalanguage.m07.s06;

import module java.base;
import module java.sql;
import java.sql.Date;

// java.base exports java.util.Date and java.sql exports java.sql.Date, so the simple name Date is ambiguous
// wherever it is used. The single-type import shadows both module imports and settles it.
public final class SqlDates {

    private SqlDates() {}

    public static Date toSqlDate(LocalDate day) {
        return Date.valueOf(day);
    }

    public static List<Date> toSqlDates(List<LocalDate> days) {
        return days.stream().map(SqlDates::toSqlDate).toList();
    }
}
