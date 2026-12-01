package com.example.artifacts;

/**
 * Участник, назначенный на эпик в роли (БА, СА, Дизайн). userId равен null для имени, введённого вручную.
 */
public record Assignee(long id, long epicId, String role, Long userId, String name) {}
