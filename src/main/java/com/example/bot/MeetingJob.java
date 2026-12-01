package com.example.bot;

import com.example.config.AppConfig;
import com.example.meeting.Meeting;
import com.example.sprint.SprintSchedule;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.quartz.SchedulerContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;

/**
 * Задача Quartz: срабатывает каждый день за несколько минут до встречи; если встреча сегодня,
 * отправляет напоминание со ссылкой на комнату и через некоторое время удаляет его.
 */
public class MeetingJob implements Job {

    private static final Logger log = LoggerFactory.getLogger(MeetingJob.class);

    @Override
    public void execute(JobExecutionContext context) {
        try {
            SchedulerContext ctx = context.getScheduler().getContext();
            ReminderBot bot = (ReminderBot) ctx.get("bot");
            SprintSchedule sprints = (SprintSchedule) ctx.get("sprints");
            AppConfig config = (AppConfig) ctx.get("config");
            Meeting.Type type = Meeting.Type.valueOf(context.getMergedJobDataMap().getString("type"));

            LocalDate today = config.today();
            if (!type.occursOn(sprints, today)) {
                return;
            }

            bot.sendMeetingReminder(config.chatId(), config.meetings().get(type), ReminderBot.MEETING_RETRIES);
        } catch (Exception e) {
            log.error("Failed to send meeting reminder", e);
        }
    }
}
