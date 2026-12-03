package com.example.bot;

import org.quartz.Job;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Задача Quartz, которая снимает закреп с ранее закреплённого сообщения.
 *
 * Машина с ботом регулярно теряет сеть около 2 часов ночи — как раз когда срабатывает
 * открепление. Поэтому неудачная попытка не бросается, а перепланируется: каждые
 * {@link ReminderBot#UNPIN_RETRY_DELAY}, не больше {@link ReminderBot#MAX_UNPIN_ATTEMPTS} раз,
 * иначе сообщение так и останется висеть в закрепе.
 */
public class UnpinJob implements Job {

    private static final Logger log = LoggerFactory.getLogger(UnpinJob.class);

    @Override
    public void execute(JobExecutionContext context) {
        try {
            ReminderBot bot = (ReminderBot) context.getScheduler().getContext().get("bot");
            JobDataMap data = context.getMergedJobDataMap();
            long chatId = data.getLong("chatId");
            int messageId = data.getInt("messageId");
            int attempt = data.containsKey("attempt") ? data.getInt("attempt") : 0;

            try {
                bot.unpinMessage(chatId, messageId);
            } catch (RuntimeException e) {
                if (attempt >= ReminderBot.MAX_UNPIN_ATTEMPTS) {
                    log.error("Giving up unpinning: chatId={}, messageId={} after {} attempts",
                            chatId, messageId, attempt + 1);
                } else {
                    log.warn("Unpin failed (chatId={}, messageId={}), next attempt {}/{} in {}",
                            chatId, messageId, attempt + 2, ReminderBot.MAX_UNPIN_ATTEMPTS + 1,
                            ReminderBot.UNPIN_RETRY_DELAY);
                    bot.scheduleUnpinRetry(chatId, messageId, attempt + 1);
                }
            }
        } catch (Exception e) {
            log.error("Failed to unpin message", e);
        }
    }
}
