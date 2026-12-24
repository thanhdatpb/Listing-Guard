package com.thanhdatpb.listingguard.api.app.settings;

import com.thanhdatpb.listingguard.api.console.workspace.BoardViews;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The screens of "Cài đặt" (ADR-084) as finished parts: a page is a list of blocks, a block holds sentences, figures, tables and forms, and a form holds the fields
 * it sends. Every text is already in the reader's language and every value already written, so the screen draws what it is given and holds no rule.
 */
public final class SettingsViews {

    private SettingsViews() {
    }

    /** One thing a select offers. {@code hint} says in one line what choosing it means, and is shown under the select while it is chosen; null for most. */
    @Schema(name = "SettingsChoice")
    public record Choice(String value, String label, @Schema(nullable = true) String hint) {

        public Choice(String value, String label) {
            this(value, label, null);
        }
    }

    /**
     * One thing a form sends. {@code type} is {@code text}, {@code textarea}, {@code textfile} (a text area that can also be filled from a file), {@code select}, {@code checkbox},
     * {@code secret} (a value shown once, read-only, with a button that copies it) or {@code hidden}; a checkbox is sent as {@code "true"} or
     * {@code "false"}; {@code max} is 0 when there is no limit.
     */
    @Schema(name = "SettingsField")
    public record Field(String name, String type, String label, String value, String hint, int max, boolean required, List<Choice> options) {

        public static Field hidden(String name, String value) {
            return new Field(name, "hidden", name, value, null, 0, false, List.of());
        }

        public static Field text(String name, String label, String value, String hint, int max, boolean required) {
            return new Field(name, "text", label, value, hint, max, required, List.of());
        }

        public static Field textarea(String name, String label, String value, String hint, int max, boolean required) {
            return new Field(name, "textarea", label, value, hint, max, required, List.of());
        }

        public static Field textfile(String name, String label, String value, String hint, int max, boolean required) {
            return new Field(name, "textfile", label, value, hint, max, required, List.of());
        }

        public static Field secret(String name, String label, String value, String hint) {
            return new Field(name, "secret", label, value, hint, 0, false, List.of());
        }

        public static Field select(String name, String label, String value, String hint, List<Choice> options) {
            return new Field(name, "select", label, value, hint, 0, false, options);
        }

        public static Field checkbox(String name, String label, boolean value, String hint) {
            return new Field(name, "checkbox", label, String.valueOf(value), hint, 0, false, List.of());
        }
    }

    /**
     * @param action   the page and the action it is sent to, {@code members/add}; {@code confirm} is the question to answer first, or null
     * @param alt      a second action the same fields can be sent to (a preview next to a save), or null
     * @param altLabel the word of the button of {@code alt}
     */
    @Schema(name = "SettingsForm")
    public record Form(String id, String action, String title, String submit, String confirm, List<Field> fields, String alt, String altLabel) {

        public Form(String id, String action, String title, String submit, String confirm, List<Field> fields) {
            this(id, action, title, submit, confirm, fields, null, null);
        }
    }

    /** One line of a list that has actions of its own: who or what it is, a sentence, and the forms that act on it. */
    @Schema(name = "SettingsItem")
    public record Item(String id, String title, String note, List<Form> forms) {
    }

    /** @param links pages or files that belong to the block, shown under it */
    @Schema(name = "SettingsBlock")
    public record Block(String id, String title, String note, List<BoardViews.Figure> figures, List<BoardViews.Table> tables, List<Form> forms,
                        List<Item> items, List<Tab> links) {

        public static Block of(String id, String title, String note) {
            return new Block(id, title, note, List.of(), List.of(), List.of(), List.of(), List.of());
        }

        public Block note(String note) {
            return new Block(id, title, note, figures, tables, forms, items, links);
        }

        public Block figures(List<BoardViews.Figure> figures) {
            return new Block(id, title, note, figures, tables, forms, items, links);
        }

        public Block tables(List<BoardViews.Table> tables) {
            return new Block(id, title, note, figures, tables, forms, items, links);
        }

        public Block forms(List<Form> forms) {
            return new Block(id, title, note, figures, tables, forms, items, links);
        }

        public Block items(List<Item> items) {
            return new Block(id, title, note, figures, tables, forms, items, links);
        }

        public Block links(List<Tab> links) {
            return new Block(id, title, note, figures, tables, forms, items, links);
        }
    }

    /**
     * A page of the settings, or a link to one: where it is, and whether it is the page the reader is on. {@code group} is the heading it stands under in the menu
     * "Quản trị" (ADR-126); null everywhere else.
     */
    @Schema(name = "SettingsTab")
    public record Tab(String label, String href, boolean current, @Schema(nullable = true) String group) {

        public Tab(String label, String href, boolean current) {
            this(label, href, current, null);
        }
    }

    /**
     * @param project  the project the page works on, or null for a page that works on none
     * @param projects the projects the reader may choose between, or empty when there is no choice
     * @param links    other pages that belong to what is shown (the pages of a project), apart from the tabs
     * @param refresh  seconds after which the page is read again while something on it is still working (a background audit), 0 for none
     */
    @Schema(name = "SettingsPage")
    public record Page(String title, String intro, List<Tab> tabs, String project, List<Choice> projects, List<Tab> links, List<Block> blocks, int refresh) {

        public Page(String title, String intro, List<Tab> tabs, String project, List<Choice> projects, List<Tab> links, List<Block> blocks) {
            this(title, intro, tabs, project, projects, links, blocks, 0);
        }
    }

    /**
     * What an action did. {@code status} is {@code ok} or {@code error}; {@code next} is an address of the app to open afterwards, or null to stay; {@code blocks}
     * is what the action shows beside the page (the preview of an import), empty for most.
     */
    @Schema(name = "SettingsDone")
    public record Done(String status, String notice, String error, String next, List<Block> blocks) {

        public Done(String status, String notice, String error, String next) {
            this(status, notice, error, next, List.of());
        }

        public static Done ok(String notice, String next) {
            return new Done("ok", notice, null, next);
        }

        public static Done shown(List<Block> blocks) {
            return new Done("ok", null, null, null, blocks);
        }

        public static Done refused(String error) {
            return new Done("error", null, error, null);
        }
    }
}
