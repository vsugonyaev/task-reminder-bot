package com.example.artifacts;

/**
 * Ссылка на документ заданного типа (БТ, СТ, Макеты, ...) для эпика.
 * Название — то, что показывается в списках («СТ ВТБО», «Макеты ИБ Figma»); null — показывается тип.
 */
public record Artifact(long id, long epicId, String type, String title, String url) {

    public String displayTitle() {
        return title != null && !title.isBlank() ? title : type;
    }
}
