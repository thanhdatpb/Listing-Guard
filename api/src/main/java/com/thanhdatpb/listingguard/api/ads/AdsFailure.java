package com.thanhdatpb.listingguard.api.ads;

import com.thanhdatpb.listingguard.api.web.Problems;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

public final class AdsFailure extends ErrorResponseException {
    public AdsFailure(HttpStatus status, String code) {
        super(status, Problems.of(status, "ads-" + code, "ads." + code), null);
    }
    public static AdsFailure invalid(String code) { return new AdsFailure(HttpStatus.UNPROCESSABLE_ENTITY, code); }
    public static AdsFailure missing() { return new AdsFailure(HttpStatus.NOT_FOUND, "not-found"); }
}
