package com.example.artifacts;

/**
 * Пользователь Telegram, которого можно назначить на эпик: виден в чате или является администратором.
 */
public record Person(long userId, String name, String username) {}
