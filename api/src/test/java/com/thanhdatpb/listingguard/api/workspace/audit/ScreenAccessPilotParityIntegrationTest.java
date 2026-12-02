package com.thanhdatpb.listingguard.api.workspace.audit;

import org.springframework.test.context.TestPropertySource;

/**
 * The same comparison with the other side of the gates (ADR-080 §1.1.3): the pilot on (its pages are an ADMIN's), the tools of a pasted Sheet shown, the style
 * guide, the phrase screening and the review cases on, the policy changes and the print profiles off.
 */
@TestPropertySource(properties = {"listing-guard.console.pilot=true", "listing-guard.console.sheet-tools=true", "listing-guard.console.style-guide.enabled=true",
        "listing-guard.phrase-screening.enabled=true", "listing-guard.review-cases.enabled=true", "listing-guard.console.policy-changes-enabled=false",
        "listing-guard.console.pod-enabled=false"})
class ScreenAccessPilotParityIntegrationTest extends ScreenAccessParityIntegrationTest {
}
