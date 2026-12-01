package com.example.bot;

import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Задача Quartz, которая удаляет ранее отправленное сообщение.
 */
public class DeleteJob implements Job {

    private static final Logger log = LoggerFactory.getLogger(DeleteJob.class);

    @Override
    public void execute(JobExecutionContext context) {
        try {
            ReminderBot bot = (ReminderBot) context.getScheduler().getContext().get("bot");
            long chatId = context.getMergedJobDataMap().getLong("chatId");
            int messageId = context.getMergedJobDataMap().getInt("messageId");

            bot.deleteMessage(chatId, messageId, ReminderBot.CLEANUP_RETRIES);
        } catch (Exception e) {
            log.error("Failed to delete message", e);
        }
    }
}
