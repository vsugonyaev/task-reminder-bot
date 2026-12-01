package com.example.calendar;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.Year;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Производственный календарь РФ: выходные, федеральные праздники, перенесённые дни отдыха и рабочие субботы.
 *
 * Источник данных: isdayoff.ru (по одному символу на день года: '0' — рабочий день, '1' — выходной).
 * Каждый год кэшируется в памяти и обновляется раз в неделю, так как календарь могут скорректировать указом.
 * Если API недоступен или год ещё не опубликован, используется запасной вариант: выходные + фиксированные
 * федеральные праздники (без переносов).
 */
public class ProductionCalendar {

    private static final Logger log = LoggerFactory.getLogger(ProductionCalendar.class);

    private static final String API_URL = "https://isdayoff.ru/api/getdata?cc=ru&year=";
    private static final Duration CACHE_TTL = Duration.ofDays(7);
    /**
     * После неудачной загрузки не спрашиваем снова какое-то время: календарь опрашивается день за днём,
     * и ожидание недоступного сайта при каждом вызове задерживало запуск на минуты — так же задерживались
     * бы и напоминания.
     */
    private static final Duration RETRY_AFTER_FAILURE = Duration.ofMinutes(30);
    /** В настоящем году не меньше 104 выходных дней; меньше — значит, год ещё не опубликован. */
    private static final int MIN_DAYS_OFF = 104;

    private static final Set<MonthDay> FEDERAL_HOLIDAYS = Set.of(
            MonthDay.of(1, 1), MonthDay.of(1, 2), MonthDay.of(1, 3), MonthDay.of(1, 4),
            MonthDay.of(1, 5), MonthDay.of(1, 6), MonthDay.of(1, 7), MonthDay.of(1, 8),
            MonthDay.of(2, 23), MonthDay.of(3, 8), MonthDay.of(5, 1), MonthDay.of(5, 9),
            MonthDay.of(6, 12), MonthDay.of(11, 4)
    );

    private record YearData(String days, Instant loadedAt) {}

    private final String apiUrl;
    private final HttpClient http;
    private final Map<Integer, YearData> cache = new ConcurrentHashMap<>();
    private final Map<Integer, Instant> failedAt = new ConcurrentHashMap<>();

    public ProductionCalendar() {
        this(API_URL, Duration.ofSeconds(10));
    }

    ProductionCalendar(String apiUrl, Duration connectTimeout) {
        this.apiUrl = apiUrl;
        this.http = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
    }

    public boolean isWorkingDay(LocalDate date) {
        String days = yearData(date.getYear());
        if (days != null) {
            return days.charAt(date.getDayOfYear() - 1) == '0';
        }
        return !isWeekend(date) && !FEDERAL_HOLIDAYS.contains(MonthDay.from(date));
    }

    private String yearData(int year) {
        YearData cached = cache.get(year);
        if (cached != null && cached.loadedAt().plus(CACHE_TTL).isAfter(Instant.now())) {
            return cached.days();
        }
        Instant failed = failedAt.get(year);
        if (failed != null && failed.plus(RETRY_AFTER_FAILURE).isAfter(Instant.now())) {
            return cached != null ? cached.days() : null;
        }
        String fresh = fetch(year);
        if (fresh != null) {
            cache.put(year, new YearData(fresh, Instant.now()));
            failedAt.remove(year);
            return fresh;
        }
        failedAt.put(year, Instant.now());
        // Лучше использовать устаревшие данные, чем грубый запасной вариант
        return cached != null ? cached.days() : null;
    }

    private String fetch(int year) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(apiUrl + year))
                    .timeout(Duration.ofSeconds(15))
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            String body = response.body().trim();

            boolean valid = response.statusCode() == 200
                    && body.length() == Year.of(year).length()
                    && body.chars().allMatch(c -> c == '0' || c == '1')
                    && body.chars().filter(c -> c == '1').count() >= MIN_DAYS_OFF;
            if (!valid) {
                log.warn("Production calendar for {} is not available (HTTP {}), using fallback",
                        year, response.statusCode());
                return null;
            }
            log.info("Production calendar for {} loaded", year);
            return body;
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("Failed to load production calendar for {}, using fallback: {}", year, e.toString());
            return null;
        }
    }

    private static boolean isWeekend(LocalDate date) {
        DayOfWeek dow = date.getDayOfWeek();
        return dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY;
    }
}
