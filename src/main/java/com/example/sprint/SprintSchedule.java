package com.example.sprint;

import com.example.calendar.ProductionCalendar;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Спринты фиксированной длины, идущие подряд от опорной даты.
 *
 * Первый рабочий день спринта — день планирования: задачи закрывать нельзя,
 * поэтому вместо напоминания команда получает предупреждение.
 * Напоминания закрыть задачи отправляются в каждый следующий рабочий день спринта.
 */
public class SprintSchedule {

    public record Sprint(int number, LocalDate start, LocalDate end) {}

    private final LocalDate anchor;
    private final int lengthDays;
    private final ProductionCalendar calendar;

    public SprintSchedule(LocalDate anchor, int lengthDays, ProductionCalendar calendar) {
        this.anchor = anchor;
        this.lengthDays = lengthDays;
        this.calendar = calendar;
    }

    /** Спринт, содержащий дату; номер отсчитывается от опорного спринта (он — первый). */
    public Sprint sprintOf(LocalDate date) {
        long index = Math.floorDiv(ChronoUnit.DAYS.between(anchor, date), lengthDays);
        LocalDate start = anchor.plusDays(index * lengthDays);
        return new Sprint((int) index + 1, start, start.plusDays(lengthDays - 1));
    }

    /** Первый рабочий день спринта (пусто, если весь спринт — выходные). */
    public Optional<LocalDate> planningDay(Sprint sprint) {
        for (LocalDate d = sprint.start(); !d.isAfter(sprint.end()); d = d.plusDays(1)) {
            if (calendar.isWorkingDay(d)) {
                return Optional.of(d);
            }
        }
        return Optional.empty();
    }

    public boolean isPlanningDay(LocalDate date) {
        return planningDay(sprintOf(date)).map(date::equals).orElse(false);
    }

    public boolean isReminderDay(LocalDate date) {
        return calendar.isWorkingDay(date) && !isPlanningDay(date);
    }

    /** Последний день напоминаний спринта, содержащего дату (пусто, если таких дней нет). */
    public Optional<LocalDate> lastReminderDay(LocalDate date) {
        List<LocalDate> days = reminderDays(sprintOf(date));
        return days.isEmpty() ? Optional.empty() : Optional.of(days.getLast());
    }

    public List<LocalDate> reminderDays(Sprint sprint) {
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate d = sprint.start(); !d.isAfter(sprint.end()); d = d.plusDays(1)) {
            if (isReminderDay(d)) {
                days.add(d);
            }
        }
        return days;
    }
}
