package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.app.workbench.WorkbenchScreen;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/** ADR-081 §2.1: with the switch off, which is the default, no bean of the workbench exists. */
class WorkbenchDisabledIntegrationTest extends AuditIntegrationBase {

    @Autowired
    ApplicationContext context;

    @Test
    void noBeanOfTheWorkbenchExists() {
        assertThat(context.getBeanNamesForType(WorkbenchScreen.class)).isEmpty();
    }
}
