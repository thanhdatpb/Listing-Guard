package com.thanhdatpb.listingguard.client.model;

/**
 * One finding of a checked row, with the cell it points at.
 *
 * @param ruleId     rule id, such as {@code title_length} or a trademark rule id
 * @param level      {@code error}, {@code warning} or {@code info} for a listing rule; {@code high}, {@code medium}
 *                   or {@code low} for a trademark risk
 * @param field      listing field the finding is about, such as {@code title} or {@code tags}; null when it names none
 * @param column     header of the column the finding points at; null when the finding names no column
 * @param text       the flagged passage; null when there is no passage to show (show the cell itself)
 * @param message    short Vietnamese sentence saying what is wrong
 * @param suggestion suggestion of the rule, when it has one; null otherwise
 */
public record SheetCheckFinding(
        String ruleId,
        String level,
        String field,
        String column,
        String text,
        String message,
        String suggestion) {
}
