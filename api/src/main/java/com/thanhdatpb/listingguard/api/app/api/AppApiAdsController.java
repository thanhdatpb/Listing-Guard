package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.ads.*;
import com.thanhdatpb.listingguard.api.ads.AdsModels.*;
import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.web.Problems;
import com.thanhdatpb.listingguard.workspace.sheets.SheetRejected;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** Backend only; cookie authentication, CSRF and fresh database roles follow the existing /app-api chain. */
@RestController
@RequestMapping("/app-api/ads/accounts/{account}")
@AppNavEnabled
@AdsEnabled
class AppApiAdsController {
    private final AppApiSupport support;
    private final AdsService ads;
    private final com.thanhdatpb.listingguard.api.console.ConsoleMessages messages;
    AppApiAdsController(AppApiSupport support,AdsService ads,com.thanhdatpb.listingguard.api.console.ConsoleMessages messages) {
        this.support=support; this.ads=ads; this.messages=messages;
    }
    private Actor actor(ConsoleUser user,HttpServletRequest request) { return support.viewer(user,request).actor(); }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpPolicy")
    @GetMapping("/policy")
    ResponseEntity<AppResponse<Policy>> policy(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account) {
        return support.ok(ads.policy(actor(user,request),account),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpSavePolicy")
    @PutMapping("/policy")
    ResponseEntity<AppResponse<Policy>> policy(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@RequestBody Policy policy) {
        return support.ok(ads.policy(actor(user,request),account,policy),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpGenerateName")
    @PostMapping("/names")
    ResponseEntity<AppResponse<String>> name(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@RequestBody Map<String,String> tokens) {
        return support.ok(ads.name(actor(user,request),account,tokens),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpUploadTemplate")
    @PostMapping(path="/templates",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<AppResponse<AdsService.TemplateSaved>> template(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,
            @RequestParam MultipartFile file,@RequestParam String sheet,@RequestParam(defaultValue="1") int headerRow,
            @RequestParam(defaultValue="false") boolean index,@RequestPart(required=false) Map<String,Set<String>> validValues) throws IOException {
        return support.ok(ads.template(actor(user,request),account,file.getBytes(),sheet,headerRow,validValues,index),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpListBatches")
    @GetMapping("/batches")
    ResponseEntity<AppResponse<List<Batch>>> list(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account) {
        return support.ok(ads.list(actor(user,request),account),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpCreateBatch")
    @PostMapping("/batches")
    ResponseEntity<AppResponse<Batch>> create(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@RequestBody Draft draft) {
        return support.ok(ads.create(actor(user,request),account,draft),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpGetBatch")
    @GetMapping("/batches/{batch}")
    ResponseEntity<AppResponse<Batch>> batch(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@PathVariable UUID batch) {
        return support.ok(ads.batch(actor(user,request),account,batch),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpSaveBatch")
    @PutMapping("/batches/{batch}")
    ResponseEntity<AppResponse<Batch>> save(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@PathVariable UUID batch,
            @RequestParam long version,@RequestBody Draft draft) {
        return support.ok(ads.save(actor(user,request),account,batch,version,draft),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpValidateBatch")
    @PostMapping("/batches/{batch}/validate")
    ResponseEntity<AppResponse<Validation>> validate(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@PathVariable UUID batch) {
        return support.ok(ads.validate(actor(user,request),account,batch),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpExportBatch")
    @PostMapping("/batches/{batch}/export")
    ResponseEntity<byte[]> export(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@PathVariable UUID batch,@RequestParam long version) {
        var exported=ads.export(actor(user,request),account,batch,version);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=ads-sp.xlsx").body(exported.bytes());
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpUploadResults")
    @PostMapping(path="/batches/{batch}/results",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<AppResponse<UploadResult>> results(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@PathVariable UUID batch,
            @RequestParam MultipartFile file,@RequestParam String sheet,@RequestParam(defaultValue="1") int headerRow) throws IOException {
        return support.ok(ads.results(actor(user,request),account,batch,file.getBytes(),sheet,headerRow),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpGetResults")
    @GetMapping("/batches/{batch}/results/{result}")
    ResponseEntity<AppResponse<UploadResult>> results(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@PathVariable UUID batch,@PathVariable UUID result) {
        return support.ok(ads.results(actor(user,request),account,batch,result),request);
    }
    @ExceptionHandler(AdsFailure.class)
    ResponseEntity<ProblemDetail> refused(AdsFailure failure,HttpServletRequest request) {
        var body=failure.getBody();
        body.setDetail(messages.get(org.springframework.web.servlet.support.RequestContextUtils.getLocale(request),body.getDetail()));
        return ResponseEntity.status(failure.getStatusCode()).cacheControl(CacheControl.noStore()).body(body);
    }
    @ExceptionHandler(SheetRejected.class)
    ResponseEntity<ProblemDetail> rejected(SheetRejected failure,HttpServletRequest request) {
        return ResponseEntity.unprocessableEntity().body(Problems.of(HttpStatus.UNPROCESSABLE_ENTITY,"ads-file-rejected",messages.get(org.springframework.web.servlet.support.RequestContextUtils.getLocale(request),"ads.file-rejected")));
    }
}
