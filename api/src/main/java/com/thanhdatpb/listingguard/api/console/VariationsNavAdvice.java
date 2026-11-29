package com.thanhdatpb.listingguard.api.console;

import com.thanhdatpb.listingguard.api.workspace.family.VariationsEnabled;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Tells every console page that the screen of changes not exported yet exists (ADR-070 §5), so the menu has its entry. The bean is there only while the variations are on;
 * without it the model has no such attribute, the templates print nothing for it and the menu is what it was, byte for byte.
 */
@ControllerAdvice(basePackages = "com.thanhdatpb.listingguard.api.console")
@VariationsEnabled
public class VariationsNavAdvice {

    @ModelAttribute("changesNav")
    public boolean changesNav() {
        return true;
    }
}
