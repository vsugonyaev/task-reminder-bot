package com.example.config;

import com.example.access.Permission;
import com.example.meeting.Meeting;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Function;

/**
 * Настройки приложения.
 *
 * Источники в порядке убывания приоритета:
 *  1. переменные окружения TG_BOT_TOKEN, TG_CHAT_ID (секреты лучше не держать в файлах);
 *  2. файл свойств (UTF-8): путь из переменной CONFIG_FILE, иначе ./config.properties;
 *  3. значения по умолчанию ниже.
 *
 * Все ключи — в config.example.properties.
 */
public record AppConfig(
        String botToken,
        long chatId,
        ZoneId zone,
        LocalTime reminderTime,
        LocalTime sprintStartTime,
        LocalTime unpinTime,
        LocalDate sprintAnchor,
        int sprintLengthDays,
        String scrumMaster,
        String meetingTeam,
        Duration meetingRemindBefore,
        Duration meetingDeleteAfter,
        /** Только включённые встречи (у которых задана комната). */
        Map<Meeting.Type, Meeting> meetings,
        /** Через столько удаляются команды и ответы бота на них. */
        Duration commandsDeleteAfter,
        /** Включение/выключение команд артефактов; когда выключено, БД не открывается и работают только напоминания. */
        boolean artifactsEnabled,
        Path artifactsDbPath,
        List<String> artifactTypes,
        List<String> artifactRoles,
        /** Роль -> тег участника, предлагаемый первым при выборе исполнителей (БА -> BA). */
        Map<String, String> artifactRoleTags,
        /** Типы, чьи ссылки зависят от системы («СТ ВТБО», «СТ ВТБ Про»); у остальных типов одна ссылка с названием типа. */
        List<String> artifactSystemTypes,
        List<String> artifactSystems,
        /** Префикс, который бот подставляет к номерам эпиков: «123» -> «STRLP-123». */
        String epicKeyPrefix,
        Duration artifactResultTtl,
        Duration artifactDialogTimeout,
        /** Чаты, где работают тестовые команды (/test); никогда не рабочий чат. */
        Set<Long> testChatIds,
        /** Право -> теги, которым оно разрешено; пустое множество — всем. */
        Map<Permission, Set<String>> accessRules,
        Path source
) {

    private static final String DEFAULT_FILE = "config.properties";

    private static final Map<String, String> DEFAULTS = Map.ofEntries(
            Map.entry("timezone", "Europe/Moscow"),
            Map.entry("reminder.time", "16:30"),
            Map.entry("sprint-start.time", "10:00"),
            Map.entry("unpin.time", "23:59"),
            Map.entry("sprint.anchor", "2026-10-07"),
            Map.entry("sprint.length-days", "14"),
            Map.entry("scrum-master", "@vsugonyaev"),
            Map.entry("meeting.team", "СУБО2_1-STRLPL"),
            Map.entry("meeting.remind-before-minutes", "5"),
            Map.entry("meeting.delete-after-minutes", "5"),
            Map.entry("meeting.planning.time", "10:00"),
            Map.entry("meeting.planning.room", "https://dion.vc/event/mestnikovat"),
            Map.entry("meeting.daily.time", "10:00"),
            Map.entry("meeting.daily.room", "https://dion.vc/event/mestnikovat"),
            Map.entry("meeting.review.time", "10:00"),
            Map.entry("meeting.review.room", "https://dion.vc/event/ptohov"),
            Map.entry("commands.delete-after-minutes", "5"),
            Map.entry("artifacts.enabled", "false"),
            Map.entry("artifacts.db-path", "artifacts.db"),
            Map.entry("artifacts.types", "БТ, СТ, Макеты, ТПиС, ПТР, ПМИ, ПСИ, ТКР, ТИС, АР, АИС, Тест-план к4"),
            Map.entry("artifacts.roles", "БА, СА, Дизайн"),
            Map.entry("artifacts.role-tags", "БА=BA, СА=SA, Дизайн=Design"),
            Map.entry("artifacts.system-types", "СТ, Макеты"),
            Map.entry("artifacts.systems", "ВТБО, ВТБ Про"),
            Map.entry("artifacts.epic-key-prefix", "STRLP"),
            Map.entry("artifacts.result-delete-minutes", "5"),
            Map.entry("artifacts.dialog-timeout-minutes", "10"),
            Map.entry("telegram.test-chat-ids", ""),
            Map.entry("access.artifact-edit", "SA, BA, Design, IT-Lead, QA, PO"),
            Map.entry("access.artifact-delete", "IT-Lead, PO"),
            Map.entry("access.epic-archive", "IT-Lead, PO")
    );

    private static final Map<String, String> ENV_OVERRIDES = Map.of(
            "telegram.token", "TG_BOT_TOKEN",
            "telegram.chat-id", "TG_CHAT_ID"
    );

    public static AppConfig load() {
        String customPath = System.getenv("CONFIG_FILE");
        Path path = Path.of(customPath != null && !customPath.isBlank() ? customPath : DEFAULT_FILE);

        Properties props = new Properties();
        DEFAULTS.forEach(props::setProperty);

        boolean fileFound = Files.isRegularFile(path);
        if (fileFound) {
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                props.load(reader);
            } catch (IOException e) {
                throw new IllegalStateException("Failed to read config " + path.toAbsolutePath(), e);
            }
        } else if (customPath != null && !customPath.isBlank()) {
            throw new IllegalStateException("Config file not found: " + path.toAbsolutePath());
        }

        ENV_OVERRIDES.forEach((key, env) -> {
            String value = System.getenv(env);
            if (value != null && !value.isBlank()) {
                props.setProperty(key, value);
            }
        });

        AppConfig config = new AppConfig(
                required(props, "telegram.token", Function.identity()),
                required(props, "telegram.chat-id", Long::parseLong),
                required(props, "timezone", ZoneId::of),
                required(props, "reminder.time", LocalTime::parse),
                required(props, "sprint-start.time", LocalTime::parse),
                required(props, "unpin.time", LocalTime::parse),
                required(props, "sprint.anchor", LocalDate::parse),
                required(props, "sprint.length-days", AppConfig::positiveInt),
                required(props, "scrum-master", Function.identity()),
                required(props, "meeting.team", Function.identity()),
                required(props, "meeting.remind-before-minutes", v -> Duration.ofMinutes(positiveInt(v))),
                required(props, "meeting.delete-after-minutes", v -> Duration.ofMinutes(positiveInt(v))),
                meetings(props),
                required(props, "commands.delete-after-minutes", v -> Duration.ofMinutes(positiveInt(v))),
                required(props, "artifacts.enabled", AppConfig::bool),
                required(props, "artifacts.db-path", Path::of),
                required(props, "artifacts.types", AppConfig::list),
                required(props, "artifacts.roles", AppConfig::list),
                required(props, "artifacts.role-tags", AppConfig::pairs),
                required(props, "artifacts.system-types", AppConfig::list),
                required(props, "artifacts.systems", AppConfig::list),
                required(props, "artifacts.epic-key-prefix", AppConfig::keyPrefix),
                required(props, "artifacts.result-delete-minutes", v -> Duration.ofMinutes(positiveInt(v))),
                required(props, "artifacts.dialog-timeout-minutes", v -> Duration.ofMinutes(positiveInt(v))),
                testChatIds(props),
                accessRules(props),
                fileFound ? path.toAbsolutePath() : null
        );
        for (String t : config.artifactSystemTypes()) {
            if (!config.artifactTypes().contains(t)) {
                throw new IllegalStateException("artifacts.system-types: " + t + " is not in artifacts.types");
            }
        }
        if (config.testChatIds().contains(config.chatId())) {
            String env = System.getenv("TG_CHAT_ID");
            throw new IllegalStateException("telegram.test-chat-ids must not contain the work chat " + config.chatId()
                    + (env != null && !env.isBlank()
                    ? " (work chat is taken from env var TG_CHAT_ID, which overrides telegram.chat-id in the config)"
                    : ""));
        }
        return config;
    }

    private static Set<Long> testChatIds(Properties props) {
        Set<Long> ids = new HashSet<>();
        for (String s : optionalList(props, "telegram.test-chat-ids")) {
            try {
                ids.add(Long.parseLong(s));
            } catch (NumberFormatException e) {
                throw new IllegalStateException("Invalid value for 'telegram.test-chat-ids': " + s, e);
            }
        }
        return Set.copyOf(ids);
    }

    private static Map<Permission, Set<String>> accessRules(Properties props) {
        Map<Permission, Set<String>> rules = new EnumMap<>(Permission.class);
        for (Permission p : Permission.values()) {
            rules.put(p, Set.copyOf(optionalList(props, "access." + p.key())));
        }
        return Collections.unmodifiableMap(rules);
    }

    private static List<String> optionalList(Properties props, String key) {
        String value = props.getProperty(key, "");
        return Arrays.stream(value.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    /** meeting.&lt;type&gt;.room / meeting.&lt;type&gt;.time; пустая комната отключает встречу. */
    private static Map<Meeting.Type, Meeting> meetings(Properties props) {
        Map<Meeting.Type, Meeting> result = new EnumMap<>(Meeting.Type.class);
        for (Meeting.Type type : Meeting.Type.values()) {
            String prefix = "meeting." + type.key() + ".";
            String room = props.getProperty(prefix + "room", "").trim();
            if (room.isEmpty()) {
                continue;
            }
            if (!room.startsWith("https://") && !room.startsWith("http://")) {
                throw new IllegalStateException("Invalid value for '" + prefix + "room': must be a link, got " + room);
            }
            result.put(type, new Meeting(type, required(props, prefix + "time", LocalTime::parse), room));
        }
        return Collections.unmodifiableMap(result);
    }

    public LocalDate today() {
        return LocalDate.now(zone);
    }

    /** Как долго сообщение, отправленное сейчас, должно оставаться в закрепе (до unpin.time сегодня). */
    public Duration untilUnpinTime() {
        ZonedDateTime now = ZonedDateTime.now(zone);
        Duration d = Duration.between(now, now.with(unpinTime));
        return d.isNegative() ? Duration.ZERO : d;
    }

    /** Короткая подпись для сообщений, например «МСК» для Europe/Moscow. */
    public String zoneLabel() {
        return zone.getId().equals("Europe/Moscow") ? "МСК" : zone.getId();
    }

    private static <T> T required(Properties props, String key, Function<String, T> parser) {
        String value = props.getProperty(key);
        if (value == null || value.isBlank()) {
            String env = ENV_OVERRIDES.get(key);
            throw new IllegalStateException("Missing setting '" + key + "'"
                    + (env != null ? " (set it in config file or env var " + env + ")" : ""));
        }
        try {
            return parser.apply(value.trim());
        } catch (RuntimeException e) {
            throw new IllegalStateException("Invalid value for '" + key + "': " + value, e);
        }
    }

    private static boolean bool(String value) {
        return switch (value.toLowerCase(java.util.Locale.ROOT)) {
            case "true", "yes", "on", "1" -> true;
            case "false", "no", "off", "0" -> false;
            default -> throw new IllegalArgumentException("expected true or false");
        };
    }

    /** Только латинские буквы, как в ключах Jira. */
    private static String keyPrefix(String value) {
        if (!value.matches("[A-Za-z]+")) {
            throw new IllegalArgumentException("expected Latin letters, e.g. STRLP");
        }
        return value.toUpperCase(java.util.Locale.ROOT);
    }

    /** «a=1, b=2» -> {a=1, b=2} (в том же порядке). */
    private static Map<String, String> pairs(String value) {
        Map<String, String> result = new java.util.LinkedHashMap<>();
        for (String item : list(value)) {
            int eq = item.indexOf('=');
            if (eq <= 0 || eq == item.length() - 1) {
                throw new IllegalArgumentException("expected key=value, got " + item);
            }
            result.put(item.substring(0, eq).trim(), item.substring(eq + 1).trim());
        }
        return Collections.unmodifiableMap(result);
    }

    /** «a, b ,c» -> [a, b, c]; список не должен быть пустым или содержать дубликаты. */
    private static List<String> list(String value) {
        List<String> items = Arrays.stream(value.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        if (items.isEmpty()) {
            throw new IllegalArgumentException("list is empty");
        }
        if (new HashSet<>(items).size() != items.size()) {
            throw new IllegalArgumentException("list has duplicates");
        }
        return items;
    }

    private static int positiveInt(String value) {
        int n = Integer.parseInt(value);
        if (n <= 0) {
            throw new IllegalArgumentException("must be positive");
        }
        return n;
    }

    @Override
    public String toString() {
        // Токен никогда не логируем
        return "AppConfig[source=" + (source != null ? source : "defaults + env")
                + ", chatId=" + chatId + ", zone=" + zone
                + ", sprintStartTime=" + sprintStartTime + ", reminderTime=" + reminderTime
                + ", unpinTime=" + unpinTime + ", sprintAnchor=" + sprintAnchor
                + ", sprintLengthDays=" + sprintLengthDays + ", scrumMaster=" + scrumMaster
                + ", meetingTeam=" + meetingTeam + ", meetingRemindBefore=" + meetingRemindBefore
                + ", meetingDeleteAfter=" + meetingDeleteAfter + ", meetings=" + meetings.values()
                + ", commandsDeleteAfter=" + commandsDeleteAfter + ", artifactsEnabled=" + artifactsEnabled
                + ", artifactsDbPath=" + artifactsDbPath + ", artifactTypes=" + artifactTypes + ", artifactRoles=" + artifactRoles + ", artifactRoleTags=" + artifactRoleTags + ", artifactSystemTypes=" + artifactSystemTypes + ", artifactSystems=" + artifactSystems
                + ", epicKeyPrefix=" + epicKeyPrefix + ", artifactResultTtl=" + artifactResultTtl
                + ", artifactDialogTimeout=" + artifactDialogTimeout
                + ", testChatIds=" + testChatIds + ", accessRules=" + accessRules + "]";
    }
}
