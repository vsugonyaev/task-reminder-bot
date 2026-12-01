package com.example.access;

/**
 * Действия, ограниченные тегами участников. Ключ в конфиге: access.&lt;key&gt; = теги через запятую (пусто — всем).
 */
public enum Permission {
    /** Добавление артефактов, замена и переименование ссылок, изменение исполнителей (/artifact_add). */
    ARTIFACT_EDIT("artifact-edit"),
    /** Удаление ссылок артефактов (/artifact_add → ссылка → удалить). */
    ARTIFACT_DELETE("artifact-delete"),
    /** Архивация эпиков (/archivate). */
    EPIC_ARCHIVE("epic-archive");

    private final String key;

    Permission(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }
}
