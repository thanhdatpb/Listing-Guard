package com.thanhdatpb.listingguard.api.app.designcheck;

import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.app.ScreenAccess;
import com.thanhdatpb.listingguard.api.app.ScreenId;
import com.thanhdatpb.listingguard.api.app.Viewer;
import com.thanhdatpb.listingguard.api.app.designcheck.DesignCheckView.Answer;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.workspace.ListingContent;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignCheckException;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignChecks;
import com.thanhdatpb.listingguard.api.workspace.designcheck.DesignSteps;
import com.thanhdatpb.listingguard.image.upload.UploadedImage;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * How the screens of the design check answer: a check the person may not see is a 404, an action they may not take on one they see a 403, and a refusal they can
 * act on (the file, the name, the text, what is left to do) an answer in their words.
 */
@Component
@ConditionalOnExpression(AppNavEnabled.EXPRESSION + " && ${listing-guard.workspace.design-check.enabled:false}")
class DesignAnswers {

    private final ScreenAccess screens;
    private final ConsoleMessages messages;

    DesignAnswers(ScreenAccess screens, ConsoleMessages messages) {
        this.screens = screens;
        this.messages = messages;
    }

    /** The person, when the design check is open to them; 403 otherwise. */
    Actor actor(Viewer viewer) {
        if (!screens.open(viewer, ScreenId.DESIGN_CHECK)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return viewer.actor();
    }

    static long megabytes() {
        return UploadedImage.MAX_BYTES / (1024 * 1024);
    }

    static long megapixels() {
        return UploadedImage.MAX_PIXELS / 1_000_000;
    }

    Answer done(String key, UUID checkId) {
        return new Answer("DONE", messages.get(key), checkId.toString(), null);
    }

    /** Does something with a check and says how it went; empty for a check or a listing the person does not see. */
    Optional<Answer> of(Supplier<Answer> act) {
        try {
            return Optional.of(act.get());
        } catch (DesignCheckException e) {
            return e.reason() == DesignCheckException.Reason.NOT_FOUND ? Optional.empty() : Optional.of(refusal(e));
        }
    }

    Answer refusal(DesignCheckException e) {
        return switch (e.reason()) {
            case NOT_FOUND -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            case FORBIDDEN -> throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            default -> refused(e.reason().name().toLowerCase(Locale.ROOT));
        };
    }

    Answer refused(String reason) {
        return rejected(messages.get("app.designcheck.error." + reason, Long.toString(megabytes()), Long.toString(megapixels()),
                Integer.toString(DesignChecks.NAME_MAX), Integer.toString(ListingContent.DESIGN_TEXT_MAX), Integer.toString(DesignSteps.NOTE_MAX)));
    }

    static Answer rejected(String notice) {
        return new Answer("REJECTED", notice, null, null);
    }

    /** Why these bytes cannot be a picture, before they are looked at: nothing was sent, or it is larger than a picture may be. Null when neither is so. */
    Answer refusedFile(long size, byte[] bytes) {
        return bytes == null && size <= UploadedImage.MAX_BYTES || size <= 0 ? refused("empty") : size > UploadedImage.MAX_BYTES ? refused("too_large") : null;
    }
}
