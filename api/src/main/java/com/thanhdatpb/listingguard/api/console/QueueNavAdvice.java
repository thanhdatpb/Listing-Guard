package com.thanhdatpb.listingguard.api.console;

import com.thanhdatpb.listingguard.api.workspace.queue.QueueEnabled;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Tells every console page that the work queue exists (ADR-073 §9), so the menu has its entry; the count beside it is asked for by a small script of its own, so
 * no page waits for it. The bean is there only while the queue is on; without it the model has no such attribute and the menu is what it was, byte for byte.
 */
@ControllerAdvice(basePackages = "com.thanhdatpb.listingguard.api.console")
@QueueEnabled
public class QueueNavAdvice {

    @ModelAttribute("queueNav")
    public boolean queueNav() {
        return true;
    }
}
