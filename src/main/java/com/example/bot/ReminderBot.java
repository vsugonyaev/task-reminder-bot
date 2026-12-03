package com.example.bot;

import org.quartz.Job;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.SimpleScheduleBuilder;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.telegram.telegrambots.longpolling.util.LongPollingSingleThreadUpdateConsumer;
import org.telegram.telegrambots.meta.api.methods.pinnedmessages.PinChatMessage;
import org.telegram.telegrambots.meta.api.methods.pinnedmessages.UnpinChatMessage;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.GetMe;
import org.telegram.telegrambots.meta.api.methods.commands.SetMyCommands;
import org.telegram.telegrambots.meta.api.methods.groupadministration.GetChat;
import org.telegram.telegrambots.meta.api.methods.groupadministration.GetChatAdministrators;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.commands.BotCommand;
import org.telegram.telegrambots.meta.api.objects.commands.scope.BotCommandScopeChat;
import org.telegram.telegrambots.meta.api.objects.LinkPreviewOptions;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.chatmember.ChatMember;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import com.example.access.AccessControl;
import com.example.access.Permission;
import com.example.artifacts.ArtifactDialogs;
import com.example.artifacts.ArtifactRepository;
import com.example.artifacts.ChatApi;
import com.example.artifacts.EpicMatcher;
import com.example.artifacts.Person;
import com.example.config.AppConfig;
import com.example.meeting.Meeting;
import com.example.sprint.SprintSchedule;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.EnumSet;
import java.util.Set;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Минимальный Telegram-бот для напоминаний по расписанию.
 *
 * Команды:
 *  - /help   — что умеет бот и его команды (с учётом чата и прав пользователя)
 *  - /chatid — показывает chatId любого чата (нужен для настройки TG_CHAT_ID)
 *  - /sprint — показывает текущий спринт и его дни напоминаний
 *  - /test   — предпросмотр ближайшего напоминания (закрепляется на несколько минут); работает только в тестовых чатах, никогда в рабочем
 *  - /test start — то же для предупреждения о дне планирования спринта
 *  - /test daily|planning|review — предпросмотр напоминания о встрече (удаляется через несколько минут)
 *  - команды артефактов — см. {@link ArtifactDialogs}; работают в рабочем чате и тестовых чатах
 *    (у каждого чата свои данные)
 *  - /test_cleanup — только в тестовых чатах: удаляет данные артефактов, созданные в этом чате
 */
public class ReminderBot implements LongPollingSingleThreadUpdateConsumer, ChatApi {

    private static final Logger log = LoggerFactory.getLogger(ReminderBot.class);

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM");
    private static final LinkPreviewOptions NO_PREVIEW = LinkPreviewOptions.builder().isDisabled(true).build();

    private final TelegramClient client;
    private final Scheduler scheduler;
    private final AppConfig config;
    private final SprintSchedule sprints;
    private final AccessControl access;
    /** Null, когда артефакты выключены (artifacts.enabled=false): тогда работают только напоминания. */
    private final ArtifactDialogs artifacts;

    /**
     * @param artifactRepository null — функции артефактов отключены
     */
    public ReminderBot(TelegramClient client, Scheduler scheduler, AppConfig config, SprintSchedule sprints,
                       ArtifactRepository artifactRepository) {
        this.client = client;
        this.scheduler = scheduler;
        this.config = config;
        this.sprints = sprints;
        this.access = new AccessControl(client, config.accessRules());
        this.artifacts = artifactRepository == null ? null : new ArtifactDialogs(this, artifactRepository,
                new EpicMatcher(config.epicKeyPrefix()), config.artifactTypes(), config.artifactRoles(), config.artifactRoleTags(),
                config.artifactSystemTypes(), config.artifactSystems(),
                config.artifactResultTtl(), config.artifactDialogTimeout(), access, config.testChatIds());
    }

    private boolean isTestChat(long chatId) {
        return config.testChatIds().contains(chatId);
    }

    /** Проверки настроек рабочего чата при запуске (пишутся как предупреждения); теги важны только для артефактов. */
    public void checkChatSettings() {
        if (artifacts != null) {
            access.checkChatSettings(config.chatId());
        }
    }

    /** Показывает команды бота в меню «/» рабочего чата и тестовых чатов (тестовые чаты получают ещё и тестовые команды). */
    public void registerCommands() {
        List<BotCommand> work = new ArrayList<>();
        work.add(new BotCommand("help", "Что умеет бот"));
        work.add(new BotCommand("sprint", "Даты спринта, напоминания и встречи"));
        if (artifacts != null) {
            ArtifactDialogs.COMMANDS.forEach((cmd, description) -> work.add(new BotCommand(cmd.substring(1), description)));
        }
        registerCommands(config.chatId(), work);

        List<BotCommand> test = new ArrayList<>(work);
        test.add(new BotCommand("test", "Тест: напоминание (start | daily | planning | review)"));
        if (artifacts != null) {
            test.add(new BotCommand(ArtifactDialogs.CLEANUP_COMMAND.substring(1), "Удалить данные, созданные в этом чате"));
        }
        config.testChatIds().forEach(chatId -> registerCommands(chatId, test));
    }

    private void registerCommands(long chatId, List<BotCommand> commands) {
        try {
            client.execute(SetMyCommands.builder()
                    .commands(commands)
                    .scope(new BotCommandScopeChat(String.valueOf(chatId)))
                    .build());
        } catch (TelegramApiException e) {
            log.warn("Failed to register bot commands in chat {}: {}", chatId, e.getMessage());
        }
    }

    public void shutdown() {
        if (artifacts != null) {
            artifacts.close();
        }
    }

    @Override
    public void consume(Update update) {
        try {
            if (update.hasCallbackQuery()) {
                // Inline-кнопки с колбэками есть только в диалогах артефактов
                if (artifacts != null) {
                    artifacts.onCallback(update.getCallbackQuery());
                }
            } else if (update.hasMessage() && update.getMessage().hasText()) {
                onMessage(update.getMessage());
            }
        } catch (RuntimeException e) {
            log.error("Failed to handle update", e);
        }
    }

    private void onMessage(Message message) {
        long chatId = message.getChatId();
        // Telegram не даёт ботам список участников: запоминаем всех, кто пишет, чтобы предлагать их как исполнителей эпика
        if (artifacts != null && message.getFrom() != null && (chatId == config.chatId() || isTestChat(chatId))) {
            artifacts.rememberMember(chatId, message.getFrom());
        }
        String[] parts = message.getText().trim().split("\\s+", 2);
        String arg = parts.length > 1 ? parts[1].trim() : "";
        String command = parseCommand(parts[0]);
        if (isBotCommand(command)) {
            log.info("Command {}{} from {} in chat {}", command, arg.isEmpty() ? "" : " " + arg,
                    userLabel(message.getFrom()), chatId);
        }

        String renamedTo = ArtifactDialogs.RENAMED_COMMANDS.get(command);
        if (renamedTo != null) {
            deleteLater(chatId, message.getMessageId(), config.commandsDeleteAfter());
            if (artifacts != null && (chatId == config.chatId() || isTestChat(chatId))) {
                reply(chatId, "ℹ️ Команда переименована — используйте " + renamedTo);
            }
            return;
        }
        if (ArtifactDialogs.COMMANDS.containsKey(command) || ArtifactDialogs.CLEANUP_COMMAND.equals(command)) {
            boolean allowedChat = ArtifactDialogs.CLEANUP_COMMAND.equals(command)
                    ? isTestChat(chatId)
                    : chatId == config.chatId() || isTestChat(chatId);
            if (artifacts != null && allowedChat && message.getFrom() != null) {
                // Диалоги артефактов сами убирают за собой сообщения
                artifacts.onCommand(command, chatId, message.getFrom(), message.getMessageId());
            } else {
                deleteLater(chatId, message.getMessageId(), config.commandsDeleteAfter());
            }
            return;
        }
        if (!command.startsWith("/")) {
            if (artifacts != null && message.getFrom() != null) {
                artifacts.onText(chatId, message.getFrom(), message.getMessageId(), message.getText(),
                        message.getEntities() != null ? message.getEntities() : List.of());
            }
            return;
        }
        if (!OWN_COMMANDS.contains(command)) {
            return; // чужая команда
        }

        // Каждая команда и каждый ответ на неё удаляются через commands.delete-after-minutes
        deleteLater(chatId, message.getMessageId(), config.commandsDeleteAfter());
        try {
            switch (command) {
                case "/chatid" -> reply(chatId, "chatId: " + chatId);

                case "/sprint" -> reply(chatId, sprintInfo());

                case "/help" -> help(message);

                case "/test" -> {
                    if (!isTestChat(chatId)) {
                        log.info("Ignored /test from chat {} (test chats: {})", chatId, config.testChatIds());
                        return;
                    }
                    if (!arg.isEmpty() && !arg.equalsIgnoreCase("start")) {
                        testMeeting(chatId, arg);
                        return;
                    }
                    boolean start = arg.equalsIgnoreCase("start");
                    LocalDate day = start ? nextPlanningDay() : nextReminderDay();
                    String text = start ? sprintStartText(day) : reminderText(day) + mentionAll(chatId);
                    String msg = "🧪 <i>Тест: так будет выглядеть " + (start ? "предупреждение " : "напоминание ")
                            + DATE.format(day) + ". Сообщение удалится через "
                            + config.commandsDeleteAfter().toMinutes() + " мин.</i>\n\n" + text;
                    // Закреплено до удаления: удаление сообщения убирает его и из закрепов
                    pinMessage(chatId, reply(chatId, msg));
                }

                default -> { /* сюда не доходит: отфильтровано через OWN_COMMANDS */ }
            }
        } catch (RuntimeException e) {
            log.error("Failed to handle update in chat {}", chatId, e);
        }
    }

    private static final Set<String> OWN_COMMANDS = Set.of("/chatid", "/sprint", "/help", "/test");

    /** Команды этого бота (включая переименованные) — чужие команды не логируются. */
    private static boolean isBotCommand(String command) {
        return OWN_COMMANDS.contains(command) || ArtifactDialogs.COMMANDS.containsKey(command)
                || ArtifactDialogs.CLEANUP_COMMAND.equals(command) || ArtifactDialogs.RENAMED_COMMANDS.containsKey(command);
    }

    /** «@username (id)» или «Имя Фамилия (id)». */
    private static String userLabel(User u) {
        if (u == null) {
            return "unknown";
        }
        String name = u.getUserName() != null ? "@" + u.getUserName()
                : (u.getFirstName() + (u.getLastName() != null ? " " + u.getLastName() : "")).trim();
        return name + " (" + u.getId() + ")";
    }

    /** Отправляет ответ на команду и планирует его удаление. Возвращает id сообщения. */
    private int reply(long chatId, String html) {
        int id = sendAndGetMessageId(chatId, html);
        deleteLater(chatId, id, config.commandsDeleteAfter());
        return id;
    }

    /** Справка с учётом чата; в рабочем/тестовом чате при включённых артефактах также показывает права пользователя. */
    private void help(Message message) {
        long chatId = message.getChatId();
        HelpText.ChatKind kind = chatId == config.chatId() ? HelpText.ChatKind.WORK
                : isTestChat(chatId) ? HelpText.ChatKind.TEST
                : HelpText.ChatKind.OTHER;

        Set<Permission> rights = null;
        if (artifacts != null && kind != HelpText.ChatKind.OTHER && message.getFrom() != null) {
            rights = EnumSet.noneOf(Permission.class);
            for (Permission p : Permission.values()) {
                if (access.allowed(chatId, message.getFrom().getId(), p)) {
                    rights.add(p);
                }
            }
        }

        reply(chatId, HelpText.build(config, kind, artifacts != null, rights));
    }

    private void testMeeting(long chatId, String arg) {
        Meeting.Type type = Meeting.Type.byKey(arg);
        Meeting meeting = type != null ? config.meetings().get(type) : null;
        if (meeting == null) {
            String known = config.meetings().keySet().stream().map(Meeting.Type::key).collect(Collectors.joining(", "));
            reply(chatId, "Использование: /test, /test start, /test &lt;встреча&gt;\nВстречи: " + known);
            return;
        }
        sendMeetingReminder(chatId, meeting);
    }

    // --- Повторные попытки при сетевых сбоях для отправок по расписанию ---

    /** Без повторов: команды обрабатываются в единственном потоке обновлений, который не должен спать. */
    static final List<Duration> NO_RETRIES = List.of();
    /** Напоминания по расписанию: повторяем ~15 минут — позднее напоминание лучше потерянного. */
    static final List<Duration> SCHEDULED_RETRIES = List.of(Duration.ofSeconds(15), Duration.ofSeconds(30),
            Duration.ofMinutes(1), Duration.ofMinutes(2), Duration.ofMinutes(4), Duration.ofMinutes(8));
    /** Напоминание о встрече бесполезно после её начала: повторяем ~2 минуты. */
    static final List<Duration> MEETING_RETRIES = List.of(Duration.ofSeconds(10), Duration.ofSeconds(20),
            Duration.ofSeconds(30), Duration.ofSeconds(60));
    /** Открепление / удаление старых сообщений. */
    static final List<Duration> CLEANUP_RETRIES = List.of(Duration.ofSeconds(30), Duration.ofMinutes(1),
            Duration.ofMinutes(2));
    /**
     * Машина с ботом регулярно теряет сеть около 2 часов ночи (DNS молчит ~2 часа) — как раз когда
     * срабатывает открепление (unpin.time 23:59 МСК ≈ 02:00 локально). Короткие повторы этот провал
     * не переживают, поэтому неудачное открепление перепланируется каждые 30 минут — примерно до 10:00 МСК,
     * когда сеть точно вернётся.
     */
    static final int MAX_UNPIN_ATTEMPTS = 20;
    static final Duration UNPIN_RETRY_DELAY = Duration.ofMinutes(30);

    @FunctionalInterface
    private interface TelegramCall<T> {
        T call() throws TelegramApiException;
    }

    /**
     * Выполняет вызов Telegram, повторяя после сбоев сети и ошибок на стороне Telegram (429, 5xx)
     * с указанными задержками. Прочие ошибки Telegram (нет прав, неверный запрос) не повторяются.
     */
    private <T> T withRetries(String action, List<Duration> delays, TelegramCall<T> call) throws TelegramApiException {
        for (int attempt = 0; ; attempt++) {
            try {
                return call.call();
            } catch (TelegramApiException e) {
                if (attempt >= delays.size() || !isRetryable(e)) {
                    throw e;
                }
                Duration delay = delays.get(attempt);
                log.warn("{} failed ({}), retry {}/{} in {}", action, rootMessage(e), attempt + 1, delays.size(), delay);
                try {
                    Thread.sleep(delay.toMillis());
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    private static boolean isRetryable(TelegramApiException e) {
        if (e instanceof TelegramApiRequestException r) {
            Integer code = r.getErrorCode();
            return code != null && (code == 429 || code >= 500);
        }
        return true; // Telegram не ответил: таймаут, нет сети
    }

    private static String rootMessage(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getClass().getSimpleName() + ": " + root.getMessage();
    }

    /** Отправляет напоминание о встрече с кнопкой подключения; удаляет его через meeting.delete-after-minutes. */
    public void sendMeetingReminder(long chatId, Meeting meeting) {
        sendMeetingReminder(chatId, meeting, NO_RETRIES);
    }

    public void sendMeetingReminder(long chatId, Meeting meeting, List<Duration> retries) {
        String text = ReminderTexts.meeting(meeting, config.meetingTeam(), config.meetingRemindBefore());
        InlineKeyboardMarkup joinButton = InlineKeyboardMarkup.builder()
                .keyboardRow(new InlineKeyboardRow(InlineKeyboardButton.builder()
                        .text("🎥 Подключиться")
                        .url(meeting.room())
                        .build()))
                .build();

        SendMessage msg = SendMessage.builder()
                .chatId(String.valueOf(chatId))
                .text(text)
                .parseMode("HTML")
                .linkPreviewOptions(LinkPreviewOptions.builder().isDisabled(true).build())
                .replyMarkup(joinButton)
                .build();
        try {
            int messageId = withRetries("Meeting reminder", retries, () -> client.execute(msg)).getMessageId();
            scheduleMessageJob(DeleteJob.class, "delete", chatId, messageId, config.meetingDeleteAfter());
        } catch (TelegramApiException e) {
            throw new RuntimeException("Failed to send meeting reminder", e);
        }
    }

    /** По одному смайлу на упомянутого участника: текст напоминания (~300 символов) + 50 смайлов влезает в лимит 4096. */
    private static final int MAX_MENTIONED = 50;

    /**
     * Тихое упоминание всех, кого бот видел в чате: ряд смайлов, каждый ведёт на участника
     * (ссылки tg://user?id= уведомляют так же, как @упоминания). Пусто, когда артефакты выключены или участников ещё нет.
     */
    public String mentionAll(long chatId) {
        if (artifacts == null) {
            return "";
        }
        List<Person> members = artifacts.members(chatId);
        if (members.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("\n\n");
        members.stream().limit(MAX_MENTIONED)
                .forEach(p -> sb.append("<a href=\"tg://user?id=").append(p.userId()).append("\">🙂</a>"));
        return sb.toString();
    }

    /** Текст напоминания закрыть задачи на указанный день. */
    public String reminderText(LocalDate day) {
        boolean lastDay = sprints.lastReminderDay(day).map(day::equals).orElse(false);
        return ReminderTexts.forDay(sprints.sprintOf(day), day, lastDay);
    }

    /** Текст предупреждения о дне планирования на указанный день. */
    public String sprintStartText(LocalDate day) {
        return ReminderTexts.sprintStart(sprints.sprintOf(day), config.scrumMaster());
    }

    /** Сегодня, если сегодняшнее напоминание ещё впереди, иначе — следующий день напоминаний. */
    private LocalDate nextReminderDay() {
        return nextDay(config.reminderTime(), sprints::isReminderDay);
    }

    /** То же для предупреждения о дне планирования спринта. */
    private LocalDate nextPlanningDay() {
        return nextDay(config.sprintStartTime(), sprints::isPlanningDay);
    }

    private LocalDate nextDay(LocalTime sendTime, Predicate<LocalDate> matches) {
        LocalDate day = LocalDate.now(config.zone());
        if (!LocalTime.now(config.zone()).isBefore(sendTime)) {
            day = day.plusDays(1);
        }
        while (!matches.test(day)) {
            day = day.plusDays(1);
        }
        return day;
    }

    private String sprintInfo() {
        SprintSchedule.Sprint sprint = sprints.sprintOf(LocalDate.now(config.zone()));
        String planning = sprints.planningDay(sprint).map(DATE::format).orElse("—");
        String days = sprints.reminderDays(sprint).stream()
                .map(DATE::format)
                .collect(Collectors.joining(", "));
        String zone = " " + config.zoneLabel();
        return "🏃 <b>Спринт " + DATE.format(sprint.start()) + " — " + DATE.format(sprint.end()) + "</b>\n"
                + "⛔ Планирование, задачи не закрываем: " + planning + " (" + config.sprintStartTime() + zone + ")\n"
                + "⏰ Напоминания (" + config.reminderTime() + zone + "): " + days + "\n"
                + meetingsInfo(sprint)
                + "Следующее напоминание: " + DATE.format(nextReminderDay()) + "\n"
                + "Следующее планирование: " + DATE.format(nextPlanningDay());
    }

    private String meetingsInfo(SprintSchedule.Sprint sprint) {
        StringBuilder sb = new StringBuilder();
        for (Meeting meeting : config.meetings().values()) {
            List<String> days = new ArrayList<>();
            for (LocalDate d = sprint.start(); !d.isAfter(sprint.end()); d = d.plusDays(1)) {
                if (meeting.type().occursOn(sprints, d)) {
                    days.add(DATE.format(d));
                }
            }
            sb.append(meeting.type().emoji()).append(' ').append(meeting.type().title())
                    .append(" (").append(meeting.time()).append(' ').append(config.zoneLabel()).append("): ")
                    .append(days.isEmpty() ? "—" : String.join(", ", days)).append('\n');
        }
        return sb.toString();
    }

    /** Преобразует "/test@my_bot" в "/test". */
    private static String parseCommand(String command) {
        int at = command.indexOf('@');
        return at >= 0 ? command.substring(0, at) : command;
    }

    public void send(long chatId, String text) {
        sendAndGetMessageId(chatId, text);
    }

    public int sendAndGetMessageId(long chatId, String text) {
        return sendAndGetMessageId(chatId, text, NO_RETRIES);
    }

    private int sendAndGetMessageId(long chatId, String text, List<Duration> retries) {
        SendMessage msg = SendMessage.builder()
                .chatId(String.valueOf(chatId))
                .text(text)
                .parseMode("HTML")
                .build();
        try {
            Message sent = withRetries("Send message", retries, () -> client.execute(msg));
            return sent.getMessageId();
        } catch (TelegramApiException e) {
            throw new RuntimeException("Failed to send message", e);
        }
    }

    public void pinMessage(long chatId, int messageId) {
        pinMessage(chatId, messageId, NO_RETRIES);
    }

    private void pinMessage(long chatId, int messageId, List<Duration> retries) {
        try {
            withRetries("Pin", retries, () -> client.execute(PinChatMessage.builder()
                    .chatId(String.valueOf(chatId))
                    .messageId(messageId)
                    .disableNotification(true)
                    .build()));
        } catch (TelegramApiException e) {
            throw new RuntimeException("Failed to pin message", e);
        }
    }

    /**
     * Вызывается из UnpinJob (поток Quartz), поэтому может ждать повторных попыток.
     * При неудаче бросает исключение — UnpinJob перепланирует следующую попытку.
     */
    public void unpinMessage(long chatId, int messageId) {
        try {
            withRetries("Unpin", CLEANUP_RETRIES, () -> client.execute(UnpinChatMessage.builder()
                    .chatId(String.valueOf(chatId))
                    .messageId(messageId)
                    .build()));
            log.info("Unpinned: chatId={}, messageId={}", chatId, messageId);
        } catch (TelegramApiException e) {
            log.warn("Unpin attempt failed: chatId={}, messageId={}: {}", chatId, messageId, e.getMessage());
            throw new RuntimeException("Failed to unpin message", e);
        }
    }

    /** Планирует очередную попытку открепления (вызывается из UnpinJob, когда сеть всё ещё лежит). */
    public void scheduleUnpinRetry(long chatId, int messageId, int attempt) {
        scheduleMessageJob(UnpinJob.class, "unpin", chatId, messageId, UNPIN_RETRY_DELAY, attempt);
    }

    /**
     * Открепляет собственные сообщения бота, закреплённые до сегодняшнего дня. В Telegram нет метода
     * «список всех закрепов»: getChat возвращает только последний закреп, поэтому работаем циклом
     * «прочитать последний -> открепить -> прочитать снова». Закрепы людей и сегодняшние закрепы
     * (например, напоминание, закреплённое прямо перед перезапуском) не трогаем.
     * Вызывается при старте и перед отправкой нового закрепа: задачи открепления живут в памяти,
     * и каждый перезапуск иначе оставляет свои закрепы висеть вечно.
     */
    public void unpinStaleBotMessages(long chatId) {
        try {
            Long botId = client.execute(GetMe.builder().build()).getId();
            long todayStart = LocalDate.now(config.zone()).atStartOfDay(config.zone()).toEpochSecond();
            for (int i = 0; i < 20; i++) {
                Message pinned = client.execute(GetChat.builder().chatId(String.valueOf(chatId)).build())
                        .getPinnedMessage();
                if (pinned == null) {
                    log.info("Stale pin cleanup: no pins left in chat {}", chatId);
                    return;
                }
                if (pinned.getFrom() == null || pinned.getDate() == null) {
                    log.info("Stale pin cleanup: latest pin {} in chat {} has no author/date, leaving it",
                            pinned.getMessageId(), chatId);
                    return;
                }
                if (!botId.equals(pinned.getFrom().getId())) {
                    log.info("Stale pin cleanup: latest pin {} in chat {} is by {}, not by this bot — leaving it",
                            pinned.getMessageId(), chatId, userLabel(pinned.getFrom()));
                    return;
                }
                if (pinned.getDate() >= todayStart) {
                    log.info("Stale pin cleanup: latest pin {} in chat {} is from today — leaving it",
                            pinned.getMessageId(), chatId);
                    return;
                }
                log.info("Unpinning stale message: chatId={}, messageId={}", chatId, pinned.getMessageId());
                unpinMessage(chatId, pinned.getMessageId());
            }
            log.warn("Stopped stale pin cleanup after 20 iterations in chat {}", chatId);
        } catch (TelegramApiException | RuntimeException e) {
            log.warn("Failed to clean up stale pins in chat {}: {}", chatId, e.getMessage());
        }
    }

    // --- ChatApi (используется диалогами артефактов) ---

    @Override
    public int send(long chatId, String html, InlineKeyboardMarkup keyboard) {
        try {
            return client.execute(SendMessage.builder()
                    .chatId(String.valueOf(chatId))
                    .text(html)
                    .parseMode("HTML")
                    .linkPreviewOptions(NO_PREVIEW)
                    .replyMarkup(keyboard)
                    .build()).getMessageId();
        } catch (TelegramApiException e) {
            throw new RuntimeException("Failed to send message", e);
        }
    }

    @Override
    public void edit(long chatId, int messageId, String html, InlineKeyboardMarkup keyboard) {
        try {
            client.execute(EditMessageText.builder()
                    .chatId(String.valueOf(chatId))
                    .messageId(messageId)
                    .text(html)
                    .parseMode("HTML")
                    .linkPreviewOptions(NO_PREVIEW)
                    .replyMarkup(keyboard)
                    .build());
        } catch (TelegramApiException e) {
            // Telegram отклоняет правки, которые ничего не меняют, — это безвредно
            if (e.getMessage() == null || !e.getMessage().contains("message is not modified")) {
                throw new RuntimeException("Failed to edit message", e);
            }
        }
    }

    @Override
    public void delete(long chatId, int messageId) {
        deleteMessage(chatId, messageId);
    }

    @Override
    public void answerCallback(String callbackId, String text, boolean alert) {
        try {
            client.execute(AnswerCallbackQuery.builder()
                    .callbackQueryId(callbackId)
                    .text(text)
                    .showAlert(alert)
                    .build());
        } catch (TelegramApiException e) {
            log.warn("Failed to answer callback: {}", e.getMessage());
        }
    }

    @Override
    public List<Person> administrators(long chatId) {
        try {
            return client.execute(GetChatAdministrators.builder().chatId(String.valueOf(chatId)).build()).stream()
                    .map(ChatMember::getUser)
                    .filter(u -> !Boolean.TRUE.equals(u.getIsBot()))
                    .map(u -> new Person(u.getId(),
                            (u.getFirstName() + (u.getLastName() != null ? " " + u.getLastName() : "")).trim(),
                            u.getUserName()))
                    .toList();
        } catch (TelegramApiException e) {
            log.warn("Failed to get administrators of chat {}: {}", chatId, e.getMessage());
            return List.of();
        }
    }

    @Override
    public String memberTag(long chatId, long userId) {
        return access.tag(chatId, userId);
    }

    @Override
    public void deleteLater(long chatId, int messageId, Duration after) {
        scheduleMessageJob(DeleteJob.class, "delete", chatId, messageId, after);
    }

    public void deleteMessage(long chatId, int messageId) {
        deleteMessage(chatId, messageId, NO_RETRIES);
    }

    /** С повторами — только из задач Quartz (DeleteJob), никогда из потока обновлений. */
    public void deleteMessage(long chatId, int messageId, List<Duration> retries) {
        try {
            withRetries("Delete", retries, () -> client.execute(DeleteMessage.builder()
                    .chatId(String.valueOf(chatId))
                    .messageId(messageId)
                    .build()));
            log.info("Deleted: chatId={}, messageId={}", chatId, messageId);
        } catch (TelegramApiException e) {
            // Обычно сообщение уже удалил кто-то другой — не стоит писать stack trace
            log.warn("Failed to delete: chatId={}, messageId={}: {}", chatId, messageId, e.getMessage());
        }
    }

    /**
     * Напоминание по расписанию: отправить, закрепить, позже открепить. Вызывается из задач Quartz,
     * поэтому сетевые сбои повторяются; если закреп не удался после отправки сообщения, повторяется
     * только закреп — сообщение не дублируется.
     */
    public void sendPinAndAutoUnpin(long chatId, String text, Duration pinDuration) {
        unpinStaleBotMessages(chatId);
        int messageId = sendAndGetMessageId(chatId, text, SCHEDULED_RETRIES);
        pinMessage(chatId, messageId, SCHEDULED_RETRIES);
        scheduleMessageJob(UnpinJob.class, "unpin", chatId, messageId, pinDuration);
    }

    /** Планирует разовую задачу (открепить, удалить) для сообщения через указанную задержку. */
    private void scheduleMessageJob(Class<? extends Job> jobClass, String action,
                                    long chatId, int messageId, Duration after) {
        scheduleMessageJob(jobClass, action, chatId, messageId, after, 0);
    }

    /** То же, с номером попытки (0 = первая) в данных задачи. */
    private void scheduleMessageJob(Class<? extends Job> jobClass, String action,
                                    long chatId, int messageId, Duration after, int attempt) {
        String key = action + "_" + chatId + "_" + messageId + "_" + attempt;

        JobDetail job = JobBuilder.newJob(jobClass)
                .withIdentity(key)
                .usingJobData("chatId", chatId)
                .usingJobData("messageId", messageId)
                .usingJobData("attempt", attempt)
                .build();

        Trigger trigger = TriggerBuilder.newTrigger()
                .withIdentity("trigger_" + key)
                .startAt(Date.from(Instant.now().plus(after)))
                .withSchedule(SimpleScheduleBuilder.simpleSchedule()
                        .withMisfireHandlingInstructionFireNow())
                .build();

        try {
            scheduler.scheduleJob(job, trigger);
            log.info("{} scheduled in {}: chatId={}, messageId={}", action, after, chatId, messageId);
        } catch (SchedulerException e) {
            throw new RuntimeException("Failed to schedule " + action, e);
        }
    }
}
