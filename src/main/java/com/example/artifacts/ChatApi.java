package com.example.artifacts;

import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;

import java.time.Duration;
import java.util.List;

/**
 * Операции Telegram, нужные диалогам артефактов. Все тексты — Telegram HTML, превью ссылок отключены.
 */
public interface ChatApi {

    /** Возвращает id отправленного сообщения. Клавиатура может быть null. */
    int send(long chatId, String html, InlineKeyboardMarkup keyboard);

    void edit(long chatId, int messageId, String html, InlineKeyboardMarkup keyboard);

    void delete(long chatId, int messageId);

    void answerCallback(String callbackId, String text, boolean alert);

    void deleteLater(long chatId, int messageId, Duration after);

    /** Администраторы-люди чата (пустой список при ошибке). */
    List<Person> administrators(long chatId);

    /** Тег участника в чате (пользовательский титул для администраторов); null, если его нет или он неизвестен. */
    String memberTag(long chatId, long userId);
}
