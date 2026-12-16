package com.thanhdatpb.listingguard.trademark.scoring;

/** The user-facing levels of the package-B step-5 scorer. */
public enum Step5Level {
    FIX_NOW("Cần sửa ngay"),
    REVIEW("Nên xem"),
    OK("Ổn");

    private final String vietnamese;

    Step5Level(String vietnamese) {
        this.vietnamese = vietnamese;
    }

    public String vietnamese() {
        return vietnamese;
    }
}
