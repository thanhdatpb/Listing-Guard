package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.workspace.workbench.WorkbenchProperties;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Where a link to a listing leads (ADR-081 §2.1): with the Workbench on, to the Workbench, the main screen to work on a listing; otherwise to the page of the
 * listing, as before. The list, the list by family (a row that is one listing), the work queue, the quick search and "previous" and "next" ask here, so they
 * cannot disagree. Links that need what only the page of the listing has (the review of ADR-072, the changes of a family, the e-mails) do not: that page stays,
 * and the Workbench links to it. The templates read it as {@code listingLinks}.
 */
@ControllerAdvice(basePackages = "com.thanhdatpb.listingguard.api.console")
@ConditionalOnExpression("${listing-guard.console.enabled:false} && ${listing-guard.workspace.enabled:false}")
public class ListingLinks {

    /** Its bean exists only while the Workbench is on, with all the parts it needs. */
    private final ObjectProvider<WorkbenchProperties> workbench;

    public ListingLinks(ObjectProvider<WorkbenchProperties> workbench) {
        this.workbench = workbench;
    }

    /** The address a listing is opened at; the query of the list the person came from may be appended. */
    public String open(UUID listingId) {
        return (workbench.getIfAvailable() == null ? "/console/workspace/listings/" : "/console/workbench/") + listingId;
    }

    @ModelAttribute("listingLinks")
    public ListingLinks listingLinks() {
        return this;
    }
}
