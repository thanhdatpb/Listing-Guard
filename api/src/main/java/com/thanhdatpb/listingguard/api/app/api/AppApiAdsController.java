package com.thanhdatpb.listingguard.api.app.api;

import com.thanhdatpb.listingguard.api.ads.*;
import com.thanhdatpb.listingguard.api.ads.AdsModels.*;
import com.thanhdatpb.listingguard.api.app.AppNavEnabled;
import com.thanhdatpb.listingguard.api.console.ConsoleDates;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.web.servlet.support.RequestContextUtils;
import com.thanhdatpb.listingguard.api.web.Problems;
import com.thanhdatpb.listingguard.workspace.sheets.SheetRejected;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** The screen "Quảng cáo" (ADR-097, ADR-100): cookie authentication, CSRF and fresh database roles follow the existing /app-api chain. */
@RestController
@RequestMapping("/app-api/ads")
@AppNavEnabled
@AdsEnabled
class AppApiAdsController {
    @Schema(name="AdsSpAccount")
    record AccountChoice(UUID id, String name, @Schema(nullable=true) UUID projectId) {}
    @Schema(name="AdsSpTemplateView")
    record TemplateView(String uploadedAt, String dialect, List<AdsSheets.PreviewColumn> columns, Map<String,Set<String>> validValues) {}
    @Schema(name="AdsSpBidFile")
    record BidFileView(int keywords, String uploadedAt) {}
    @Schema(name="AdsSpSetup")
    record SetupView(Policy policy, AdsService.Rights rights, @Schema(nullable=true) TemplateView template, int indexedEntities,
                     @Schema(nullable=true) BidFileView bids, List<AdsService.Person> sellers, Product product, List<Product> products) {}
    @Schema(name="AdsSpSkuChoice")
    record SkuView(String sku, SkuState state, Risk risk, boolean live, boolean usable, @Schema(nullable=true) String reason) {}
    @Schema(name="AdsSpSkuPage")
    record SkuPageView(List<SkuView> items, long total, int page, int pages) {}
    @Schema(name="AdsSpBatchLine")
    record BatchLine(UUID id, String name, String marketplace, Status status, long version, String created,
                     @Schema(nullable=true) String author, @Schema(nullable=true) UUID assignedTo, @Schema(nullable=true) String assignee, Product product) {}
    @Schema(name="AdsSpFindingView")
    record FindingView(@Schema(nullable=true) UUID rowId, Level level, String code, String message, @Schema(nullable=true) String matchedMark) {}
    @Schema(name="AdsSpValidationView")
    record ValidationView(List<FindingView> findings, boolean blocked) {}
    @Schema(name="AdsSpLatestResults")
    record LatestResults(@Schema(nullable=true) UploadResult result) {}
    @Schema(name="AdsSpFillRequest")
    record FillRequest(String marketplace, BidLevel level, List<Row> rows, @Schema(nullable=true) Product product) {}
    @Schema(name="AdsSpFilled")
    record FilledView(List<Row> rows, List<UUID> missing, int filled) {}
    @Schema(name="AdsSpCopyRequest")
    record CopyRequest(@Schema(nullable=true) String name) {}
    @Schema(name="AdsSpAssignRequest")
    record AssignRequest(@Schema(nullable=true) UUID assignee) {}
    @Schema(name="AdsSpBidsSaved")
    record BidsSaved(int keywords) {}

    private static final String ACCOUNT = "/accounts/{account}";
    private final AppApiSupport support;
    private final AdsService ads;
    private final ConsoleMessages messages;
    AppApiAdsController(AppApiSupport support,AdsService ads,ConsoleMessages messages) {
        this.support=support; this.ads=ads; this.messages=messages;
    }
    private String text(HttpServletRequest request,String key) {
        return messages.get(RequestContextUtils.getLocale(request),key);
    }

    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpAccounts")
    @GetMapping("/accounts")
    ResponseEntity<AppResponse<List<AccountChoice>>> accounts(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request) {
        return support.ok(ads.accounts(support.viewer(user,request).actor()).stream().map(a->new AccountChoice(a.id(),a.name(),a.projectId())).toList(),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpSetup")
    @GetMapping(ACCOUNT+"/setup")
    ResponseEntity<AppResponse<SetupView>> setup(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,
            @RequestParam(required=false) Product product) {
        var setup=ads.setup(support.viewer(user,request).actor(),account,product);
        TemplateView template=null;
        if(setup.template()!=null) {
            var stored=setup.template().template();
            var fields=new HashMap<Integer,String>();
            stored.columns().forEach((field,column)->fields.put(column,field));
            var columns=new ArrayList<AdsSheets.PreviewColumn>();
            for(int c=0;c<stored.headers().size();c++) { columns.add(new AdsSheets.PreviewColumn(stored.headers().get(c),fields.get(c))); }
            template=new TemplateView(ConsoleDates.dateTime(messages,setup.template().uploadedAt()),stored.dialect(),columns,stored.validValues());
        }
        var bids=setup.bids()==null?null:new BidFileView(setup.bids().count(),ConsoleDates.dateTime(messages,setup.bids().uploadedAt()));
        return support.ok(new SetupView(setup.policy(),setup.rights(),template,setup.indexedEntities(),bids,setup.sellers(),setup.product(),setup.products()),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpPolicy")
    @GetMapping(ACCOUNT+"/policy")
    ResponseEntity<AppResponse<Policy>> policy(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account) {
        return support.ok(ads.policy(support.viewer(user,request).actor(),account),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpSavePolicy")
    @PutMapping(ACCOUNT+"/policy")
    ResponseEntity<AppResponse<Policy>> policy(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@RequestBody Policy policy) {
        return support.ok(ads.policy(support.viewer(user,request).actor(),account,policy),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpGenerateName")
    @PostMapping(ACCOUNT+"/names")
    ResponseEntity<AppResponse<String>> name(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@RequestBody Map<String,String> tokens) {
        return support.ok(ads.name(support.viewer(user,request).actor(),account,tokens),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpPreviewFile")
    @PostMapping(path=ACCOUNT+"/preview",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<AppResponse<AdsSheets.Preview>> preview(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,
            @RequestParam MultipartFile file,@RequestParam(required=false) String sheet,@RequestParam(defaultValue="1") int headerRow,
            @RequestParam(required=false) Product product) throws IOException {
        var read=ads.preview(support.viewer(user,request).actor(),account,product,file.getBytes(),sheet,headerRow);
        if(read.problem()!=null) {
            read=new AdsSheets.Preview(read.sheets(),read.sheet(),read.headerRow(),read.rows(),read.columns(),read.missingLists(),text(request,read.problem()));
        }
        return support.ok(read,request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpUploadTemplate")
    @PostMapping(path=ACCOUNT+"/templates",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<AppResponse<AdsService.TemplateSaved>> template(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,
            @RequestParam MultipartFile file,@RequestParam String sheet,@RequestParam(defaultValue="1") int headerRow,
            @RequestParam(defaultValue="false") boolean index,@RequestPart(required=false) Map<String,Set<String>> validValues,
            @RequestParam(required=false) Product product) throws IOException {
        return support.ok(ads.template(support.viewer(user,request).actor(),account,product,file.getBytes(),sheet,headerRow,validValues,index),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpUploadSuggestedBids")
    @PostMapping(path=ACCOUNT+"/suggested-bids",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<AppResponse<BidsSaved>> suggestedBids(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,
            @RequestParam MultipartFile file,@RequestParam(required=false) String sheet,@RequestParam(defaultValue="1") int headerRow) throws IOException {
        return support.ok(new BidsSaved(ads.suggestedBids(support.viewer(user,request).actor(),account,file.getBytes(),sheet,headerRow)),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpFillBids")
    @PostMapping(ACCOUNT+"/suggested-bids/fill")
    ResponseEntity<AppResponse<FilledView>> fill(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@RequestBody FillRequest body) {
        var filled=ads.fill(support.viewer(user,request).actor(),account,body.product(),body.marketplace(),body.level(),body.rows());
        return support.ok(new FilledView(filled.rows(),filled.missing(),filled.filled()),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpSkus")
    @GetMapping(ACCOUNT+"/skus")
    ResponseEntity<AppResponse<SkuPageView>> skus(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,
            @RequestParam(required=false) String q,@RequestParam(defaultValue="0") int page) {
        var found=ads.skus(support.viewer(user,request).actor(),account,q,page);
        var items=found.items().stream().map(item->{
            var answer=item.answer();
            String reason=answer.usable()?null:text(request,"ads."+"sku-"+answer.state().name().toLowerCase(Locale.ROOT).replace('_','-'));
            return new SkuView(item.sku(),answer.state(),answer.risk(),answer.live(),answer.usable(),reason);
        }).toList();
        return support.ok(new SkuPageView(items,found.total(),found.page(),found.pages()),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpListBatches")
    @GetMapping(ACCOUNT+"/batches")
    ResponseEntity<AppResponse<List<BatchLine>>> list(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account) {
        return support.ok(ads.list(support.viewer(user,request).actor(),account).stream().map(b->new BatchLine(b.id(),b.name(),b.marketplace(),b.status(),b.version(),
            ConsoleDates.dateTime(messages,b.createdAt()),b.author(),b.assignedTo(),b.assignee(),b.product())).toList(),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpCreateBatch")
    @PostMapping(ACCOUNT+"/batches")
    ResponseEntity<AppResponse<Batch>> create(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@RequestBody Draft draft) {
        return support.ok(ads.create(support.viewer(user,request).actor(),account,draft),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpGetBatch")
    @GetMapping(ACCOUNT+"/batches/{batch}")
    ResponseEntity<AppResponse<Batch>> batch(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@PathVariable UUID batch) {
        return support.ok(ads.batch(support.viewer(user,request).actor(),account,batch),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpSaveBatch")
    @PutMapping(ACCOUNT+"/batches/{batch}")
    ResponseEntity<AppResponse<Batch>> save(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@PathVariable UUID batch,
            @RequestParam long version,@RequestBody Draft draft) {
        return support.ok(ads.save(support.viewer(user,request).actor(),account,batch,version,draft),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpCopyBatch")
    @PostMapping(ACCOUNT+"/batches/{batch}/copy")
    ResponseEntity<AppResponse<Batch>> copy(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@PathVariable UUID batch,
            @RequestBody CopyRequest body) {
        return support.ok(ads.copy(support.viewer(user,request).actor(),account,batch,body.name()),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpAssignBatch")
    @PutMapping(ACCOUNT+"/batches/{batch}/assignee")
    ResponseEntity<AppResponse<Batch>> assign(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@PathVariable UUID batch,
            @RequestBody AssignRequest body) {
        return support.ok(ads.assign(support.viewer(user,request).actor(),account,batch,body.assignee()),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpValidateBatch")
    @PostMapping(ACCOUNT+"/batches/{batch}/validate")
    ResponseEntity<AppResponse<ValidationView>> validate(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@PathVariable UUID batch) {
        var result=ads.validate(support.viewer(user,request).actor(),account,batch);
        var findings=result.findings().stream().map(f->new FindingView(f.rowId(),f.level(),f.code(),text(request,f.messageKey()),f.matchedMark())).toList();
        return support.ok(new ValidationView(findings,result.blocked()),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpExportBatch")
    @PostMapping(ACCOUNT+"/batches/{batch}/export")
    ResponseEntity<byte[]> export(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@PathVariable UUID batch,@RequestParam long version) {
        var exported=ads.export(support.viewer(user,request).actor(),account,batch,version);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=ads-"+exported.product().name().toLowerCase(Locale.ROOT)+".xlsx").body(exported.bytes());
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpUploadResults")
    @PostMapping(path=ACCOUNT+"/batches/{batch}/results",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<AppResponse<UploadResult>> results(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@PathVariable UUID batch,
            @RequestParam MultipartFile file,@RequestParam String sheet,@RequestParam(defaultValue="1") int headerRow) throws IOException {
        return support.ok(ads.results(support.viewer(user,request).actor(),account,batch,file.getBytes(),sheet,headerRow),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpLatestResults")
    @GetMapping(ACCOUNT+"/batches/{batch}/results")
    ResponseEntity<AppResponse<LatestResults>> latest(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@PathVariable UUID batch) {
        return support.ok(new LatestResults(ads.latestResults(support.viewer(user,request).actor(),account,batch).orElse(null)),request);
    }
    @io.swagger.v3.oas.annotations.Operation(operationId="adsSpGetResults")
    @GetMapping(ACCOUNT+"/batches/{batch}/results/{result}")
    ResponseEntity<AppResponse<UploadResult>> results(@AuthenticationPrincipal ConsoleUser user,HttpServletRequest request,@PathVariable UUID account,@PathVariable UUID batch,@PathVariable UUID result) {
        return support.ok(ads.results(support.viewer(user,request).actor(),account,batch,result),request);
    }
    @ExceptionHandler(AdsFailure.class)
    ResponseEntity<ProblemDetail> refused(AdsFailure failure,HttpServletRequest request) {
        var body=failure.getBody();
        String detail=text(request,body.getDetail());
        Object at=body.getProperties()==null?null:body.getProperties().get("at");
        body.setDetail(at==null?detail:at+": "+detail);
        return ResponseEntity.status(failure.getStatusCode()).cacheControl(CacheControl.noStore()).body(body);
    }
    @ExceptionHandler(SheetRejected.class)
    ResponseEntity<ProblemDetail> rejected(SheetRejected failure,HttpServletRequest request) {
        return ResponseEntity.unprocessableEntity().body(Problems.of(HttpStatus.UNPROCESSABLE_ENTITY,"ads-file-rejected",text(request,"ads.file-rejected")));
    }
}
