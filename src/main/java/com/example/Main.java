package com.example;

import com.example.artifacts.ArtifactRepository;
import com.example.bot.MeetingJob;
import com.example.bot.ReminderBot;
import com.example.bot.ReminderJob;
import com.example.bot.SprintStartJob;
import com.example.calendar.ProductionCalendar;
import com.example.config.AppConfig;
import com.example.meeting.Meeting;
import com.example.sprint.SprintSchedule;
import org.quartz.*;
import org.quartz.impl.StdSchedulerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.longpolling.TelegramBotsLongPollingApplication;

import java.time.LocalTime;
import java.util.TimeZone;

import static org.quartz.JobBuilder.newJob;
import static org.quartz.TriggerBuilder.newTrigger;

/**
 * Запускает Telegram-бота и планировщик Quartz.
 *
 * Расписание (время и параметры спринтов задаются в config.properties, см. {@link AppConfig}):
 *  - день планирования (первый рабочий день спринта) — предупреждение, что сегодня задачи не закрываем;
 *  - каждый следующий рабочий день спринта — напоминание закрыть задачи;
 *  - за несколько минут до встреч команды (планирование / дейлик / обзор) — напоминание со ссылкой на комнату.
 * Выходные и праздники берутся из производственного календаря РФ.
 */
public class Main {

    private static final Logger log = LoggerFactory.getLogger(Main.class);

    public static void main(String[] args) {
        try {
            start();
        } catch (Exception e) {
            // Без явного выхода JVM продолжит работать на потоках Quartz, и бот зависнет наполовину запущенным;
            // выход позволяет супервизору (run.cmd / systemd) перезапустить его, например когда появится сеть
            log.error("Startup failed, exiting", e);
            System.exit(1);
        }
    }

    private static void start() throws Exception {
        AppConfig config = AppConfig.load();
        log.info("Loaded {}", config);

        SprintSchedule sprints = new SprintSchedule(
                config.sprintAnchor(), config.sprintLengthDays(), new ProductionCalendar());
        Scheduler scheduler = StdSchedulerFactory.getDefaultScheduler();

        // Артефакты по умолчанию выключены (artifacts.enabled) — тогда работают только напоминания, а БД не открывается
        ArtifactRepository artifactRepository = config.artifactsEnabled()
                ? new ArtifactRepository(config.artifactsDbPath(), config.chatId())
                : null;
        log.info("Artifacts: {}", config.artifactsEnabled() ? "enabled" : "disabled");
        ReminderBot bot = new ReminderBot(new OkHttpTelegramClient(config.botToken()), scheduler, config, sprints,
                artifactRepository);
        scheduler.getContext().put("bot", bot);
        scheduler.getContext().put("sprints", sprints);
        scheduler.getContext().put("config", config);

        TelegramBotsLongPollingApplication botsApplication = new TelegramBotsLongPollingApplication();
        botsApplication.registerBot(config.botToken(), bot);
        bot.registerCommands();
        bot.checkChatSettings();
        // Задачи снятия закрепа живут в памяти: закреплённые до перезапуска сообщения иначе останутся висеть вечно
        bot.unpinStaleBotMessages(config.chatId());

        // Обе задачи срабатывают каждый день и сами решают, их ли сегодня день
        scheduleDaily(scheduler, ReminderJob.class, "reminder", config.reminderTime(), config);
        scheduleDaily(scheduler, SprintStartJob.class, "sprintStart", config.sprintStartTime(), config);
        for (Meeting meeting : config.meetings().values()) {
            LocalTime remindAt = meeting.time().minus(config.meetingRemindBefore());
            JobDetail job = newJob(MeetingJob.class)
                    .withIdentity("meeting_" + meeting.type().key() + "Job")
                    .usingJobData("type", meeting.type().name())
                    .build();
            scheduler.scheduleJob(job, dailyTrigger("meeting_" + meeting.type().key(), remindAt, config));
        }
        scheduler.start();

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            log.info("Shutting down...");
            try {
                scheduler.shutdown();
                botsApplication.close();
                bot.shutdown();
                if (artifactRepository != null) {
                    artifactRepository.close();
                }
            } catch (Exception e) {
                log.error("Error during shutdown", e);
            }
        }));

        SprintSchedule.Sprint sprint = sprints.sprintOf(config.today());
        log.info("Bot started. Current sprint {} — {}, planning day: {}, reminder days: {}",
                sprint.start(), sprint.end(), sprints.planningDay(sprint).orElse(null), sprints.reminderDays(sprint));
        log.info("Use /chatid in the target group to get the chat id, /sprint to see the schedule.");
    }

    private static void scheduleDaily(Scheduler scheduler, Class<? extends Job> jobClass, String name,
                                      LocalTime time, AppConfig config) throws SchedulerException {
        JobDetail job = newJob(jobClass)
                .withIdentity(name + "Job")
                .build();

        scheduler.scheduleJob(job, dailyTrigger(name, time, config));
    }

    private static Trigger dailyTrigger(String name, LocalTime time, AppConfig config) {
        return newTrigger()
                .withIdentity(name + "Trigger")
                .withSchedule(CronScheduleBuilder
                        .dailyAtHourAndMinute(time.getHour(), time.getMinute())
                        .inTimeZone(TimeZone.getTimeZone(config.zone())))
                .build();
    }
}
