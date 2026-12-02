package com.thanhdatpb.listingguard.api.workspace.alerts;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.SubjectKind;
import com.thanhdatpb.listingguard.api.workspace.alerts.AlertModels.Urgency;
import com.thanhdatpb.listingguard.api.workspace.audit.AlertDigest;
import com.thanhdatpb.listingguard.api.workspace.audit.AuditTypes.Level;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The text of one person's e-mail (ADR-077). Plain text, every sentence a message of both languages. What a seller or a lead gets names the SKU, the words
 * that matched, the mark, the level and the page of the listing; the owner's summary by project only counts and never quotes a listing. Every value from
 * outside is one line of a bounded width, so none can add a line or a header.
 */
public final class ProjectAlertMail {

    private ProjectAlertMail() {
    }

    /**
     * @param mine     true when the reader is the person responsible; otherwise the line is printed under its project and seller
     * @param seller   who is responsible, null for nobody
     * @param excerpt  the text around the match, null when its position is not known
     * @param asked    a request to call it a false positive waits
     */
    public record Line(boolean mine, String project, String seller, String sku, String account, String phrase, String mark, SubjectKind kind, Level level,
                       Urgency urgency, String excerpt, boolean asked, String link) {
    }

    public record GroupLine(String project, String mark, int listings, String link) {
    }

    public record ProjectCount(String project, int fresh, int fixNow, int overdue, String link) {
    }

    /**
     * @param summaryDay   the day of a daily summary, null for an e-mail sent at once
     * @param reminders    alerts of the reader's projects that nobody handled within {@code reminderDays} working days
     * @param owner        the owner's summary by project, empty for anybody else
     */
    public record Content(LocalDate summaryDay, List<GroupLine> groups, List<Line> lines, List<Line> reminders, List<ProjectCount> owner,
                          int reminderDays, int overdueDays) {

        public boolean empty() {
            return groups.isEmpty() && lines.isEmpty() && reminders.isEmpty() && owner.isEmpty();
        }
    }

    public record Mail(String subject, String body) {
    }

    public static Mail compose(ConsoleMessages messages, Locale locale, Content content, int maxRows, String preferencesLink) {
        StringBuilder body = new StringBuilder();
        boolean summary = content.summaryDay() != null;
        body.append(messages.get(locale, summary ? "alertp.intro.summary" : "alertp.intro.now")).append('\n');
        for (GroupLine group : content.groups()) {
            body.append('\n').append(messages.get(locale, "alertp.group", cell(group.mark(), 60), group.listings(), cell(group.project(), 60))).append('\n');
            link(body, messages, locale, "alertp.group.open", group.link());
        }
        int shown = 0;
        Map<String, List<Line>> sections = new LinkedHashMap<>();
        for (Line line : content.lines()) {
            String title = line.mine() ? messages.get(locale, "alertp.section.mine")
                    : messages.get(locale, "alertp.section.project", cell(line.project(), 60), line.seller() == null
                    ? messages.get(locale, "alertp.seller.none") : cell(line.seller(), 80));
            sections.computeIfAbsent(title, t -> new ArrayList<>()).add(line);
        }
        for (Map.Entry<String, List<Line>> section : sections.entrySet()) {
            if (shown == maxRows) {
                break;
            }
            body.append('\n').append(section.getKey()).append('\n');
            for (Line line : section.getValue()) {
                if (shown == maxRows) {
                    break;
                }
                line(body, messages, locale, line);
                shown++;
            }
        }
        if (content.lines().size() > shown) {
            body.append('\n').append(messages.get(locale, "alertp.more", content.lines().size() - shown)).append('\n');
        }
        if (!content.reminders().isEmpty()) {
            body.append('\n').append(messages.get(locale, "alertp.reminder", content.reminderDays())).append('\n');
            content.reminders().stream().limit(maxRows).forEach(line -> {
                body.append("- ").append(messages.get(locale, "alertp.reminder.line", cell(line.project(), 60), cell(line.sku(), 60), cell(line.mark(), 60),
                        line.seller() == null ? messages.get(locale, "alertp.seller.none") : cell(line.seller(), 80))).append('\n');
                link(body, messages, locale, "alertp.open", line.link());
            });
            if (content.reminders().size() > maxRows) {
                body.append(messages.get(locale, "alertp.more", content.reminders().size() - maxRows)).append('\n');
            }
        }
        if (!content.owner().isEmpty()) {
            body.append('\n').append(messages.get(locale, "alertp.owner")).append('\n');
            for (ProjectCount project : content.owner()) {
                body.append("- ").append(messages.get(locale, "alertp.owner.line", cell(project.project(), 60), project.fresh(), project.fixNow(),
                        project.overdue())).append('\n');
                link(body, messages, locale, "alertp.owner.open", project.link());
            }
            if (content.owner().stream().anyMatch(project -> project.overdue() > 0)) {
                body.append('\n').append(messages.get(locale, "alertp.overdue", content.overdueDays())).append('\n');
                content.owner().stream().filter(project -> project.overdue() > 0).forEach(project -> body.append("- ")
                        .append(messages.get(locale, "alertp.overdue.line", cell(project.project(), 60), project.overdue())).append('\n'));
            }
        }
        if (!preferencesLink.isBlank()) {
            body.append('\n').append(messages.get(locale, "alert.optout")).append(' ').append(preferencesLink).append('\n');
        }
        body.append('\n').append(messages.get(locale, "alert.disclaimer")).append('\n');
        return new Mail(subject(messages, locale, content), body.toString());
    }

    private static String subject(ConsoleMessages messages, Locale locale, Content content) {
        if (content.summaryDay() != null) {
            return messages.get(locale, "alertp.subject.summary",
                    DateTimeFormatter.ofPattern(messages.get(locale, "format.date"), locale).format(content.summaryDay()));
        }
        return content.lines().isEmpty() ? messages.get(locale, "alertp.subject.group") : messages.get(locale, "alertp.subject.now", content.lines().size());
    }

    private static void line(StringBuilder body, ConsoleMessages messages, Locale locale, Line line) {
        body.append("- ").append(messages.get(locale, "alertp.line.sku", cell(line.sku(), 60), cell(line.account(), 60))).append('\n');
        body.append("  ").append(messages.get(locale, "alertp.line.mark", cell(line.phrase(), 80), cell(line.mark(), 80),
                messages.get(locale, "alertp.kind." + line.kind().name().toLowerCase(Locale.ROOT)),
                messages.get(locale, "reaudit.level." + line.level().code()),
                messages.get(locale, "alertp.urgency." + line.urgency().name().toLowerCase(Locale.ROOT)))).append('\n');
        if (line.excerpt() != null) {
            body.append("  ").append(messages.get(locale, "alert.excerpt", cell(line.excerpt(), 160))).append('\n');
        }
        if (line.asked()) {
            body.append("  ").append(messages.get(locale, "alertp.asked")).append('\n');
        }
        link(body, messages, locale, "alertp.open", line.link());
    }

    private static void link(StringBuilder body, ConsoleMessages messages, Locale locale, String key, String link) {
        if (!link.isBlank()) {
            body.append("  ").append(messages.get(locale, key)).append(' ').append(link).append('\n');
        }
    }

    private static String cell(String text, int max) {
        return AlertDigest.cell(text, max);
    }
}
