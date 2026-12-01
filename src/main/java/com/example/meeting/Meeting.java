package com.example.meeting;

import com.example.sprint.SprintSchedule;

import java.time.LocalDate;
import java.time.LocalTime;

/**
 * Регулярная встреча команды, привязанная к дням спринта.
 */
public record Meeting(Type type, LocalTime time, String room) {

    public enum Type {
        /** Первый рабочий день спринта. */
        PLANNING("planning", "🗓", "Планирование спринта"),
        /** Каждый рабочий день спринта, кроме первого и последнего. */
        DAILY("daily", "☀️", "Дейлик"),
        /** Последний рабочий день спринта. */
        REVIEW("review", "🎬", "Обзор спринта");

        private final String key;
        private final String emoji;
        private final String title;

        Type(String key, String emoji, String title) {
            this.key = key;
            this.emoji = emoji;
            this.title = title;
        }

        /** Часть ключа в конфиге и аргумент /test, например «daily». */
        public String key() {
            return key;
        }

        public String emoji() {
            return emoji;
        }

        public String title() {
            return title;
        }

        public boolean occursOn(SprintSchedule sprints, LocalDate date) {
            boolean lastDay = sprints.lastReminderDay(date).map(date::equals).orElse(false);
            return switch (this) {
                case PLANNING -> sprints.isPlanningDay(date);
                case REVIEW -> lastDay;
                case DAILY -> sprints.isReminderDay(date) && !lastDay;
            };
        }

        public static Type byKey(String key) {
            for (Type t : values()) {
                if (t.key.equalsIgnoreCase(key)) {
                    return t;
                }
            }
            return null;
        }
    }
}
