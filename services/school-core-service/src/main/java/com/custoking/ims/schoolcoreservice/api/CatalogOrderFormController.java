package com.custoking.ims.schoolcoreservice.api;

import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderFormService;
import com.custoking.ims.schoolcoreservice.persistence.CatalogReadRepository;
import com.custoking.ims.schoolcoreservice.photoimport.NotebookOrderWorkbookParser;
import com.custoking.ims.schoolcoreservice.security.TenantScope;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/api/v1/supply/orders", "/api/v1/catalog/orders"})
public class CatalogOrderFormController {
    private final CatalogOrderFormService forms;
    private final CatalogReadRepository orders;
    private final String token;
    private final NotebookOrderWorkbookParser workbookParser;

    @Autowired
    public CatalogOrderFormController(CatalogOrderFormService forms, CatalogReadRepository orders,
                                      @Value("${catalog.read-token:}") String token,
                                      NotebookOrderWorkbookParser workbookParser) {
        this.forms = forms;
        this.orders = orders;
        this.token = token == null ? "" : token.trim();
        this.workbookParser = workbookParser;
    }

    public CatalogOrderFormController(CatalogOrderFormService forms, CatalogReadRepository orders, String token) {
        this(forms, orders, token, new NotebookOrderWorkbookParser());
    }

    @GetMapping("/{id}/form")
    public Map<String, Object> detail(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                      @PathVariable String id) {
        requireToken(token, "order:read");
        return detailResponse(id);
    }

    @PatchMapping("/{id}")
    public Map<String, Object> update(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                      @PathVariable String id, @RequestBody Map<String, Object> request) {
        requireToken(token, "order:update");
        forms.updateDraft(id, request);
        return detailResponse(id);
    }

    @PutMapping("/{id}/quote")
    public Map<String, Object> quote(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                     @PathVariable String id, @RequestBody Map<String, Object> request) {
        requireToken(token, "catalog:quote");
        TenantScope.requireOrderAdministrator();
        forms.quote(id, request);
        return detailResponse(id);
    }

    /**
     * Starts the tracker of a placed notebook order whose tracker is not created yet. The service queues it, commits, and
     * attempts it with no transaction open, so the answer is read afterwards.
     */
    @PostMapping("/{id}/tracker/ensure")
    public Map<String, Object> ensureTracker(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                             @PathVariable String id) {
        requireToken(token, "order:update");
        forms.ensureTracker(id);
        return Map.of("trackerPending", forms.trackerPending(id));
    }

    /**
     * Header data for the order workflow of any item: the order and its number, the item, the school, the placed lines and
     * their quantities, and the title-card quantities of a notebook order.
     */
    @GetMapping("/{id}/tracker-summary")
    public Map<String, Object> trackerSummary(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                              @PathVariable String id) {
        requireToken(token, "order:read");
        return forms.trackerSummary(id);
    }

    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> exportDetails(@RequestHeader(value="X-Catalog-Service-Token",required=false) String token,
                                                @PathVariable String id,@RequestParam String format,
                                                @RequestParam(required=false) String portalOrigin) {
        requireToken(token,"order:read");
        if (!"pdf".equals(format)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Only PDF export is available");
        final com.custoking.ims.schoolcoreservice.catalog.domain.OrderDetailsExport.File file;
        try { file=forms.exportDetails(id,format,portalOrigin); }
        catch (IllegalArgumentException invalid) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,invalid.getMessage()); }
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.contentType()))
                .header(HttpHeaders.CACHE_CONTROL,"private, no-store")
                .header("X-Content-Type-Options","nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(file.filename()).build().toString()).body(file.bytes());
    }

    @PostMapping(value="/workbook-preview",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public com.custoking.ims.schoolcoreservice.catalog.domain.AwardsWorkbookParser.Preview previewAwardsWorkbook(
            @RequestHeader(value="X-Catalog-Service-Token",required=false)String token,
            @RequestParam String category,@RequestParam MultipartFile file,@RequestParam(required=false)String orderId,
            @RequestParam(required=false)Long schoolId)throws IOException {
        requireToken(token,orderId==null?"order:create":"order:update");
        if(file.getSize()>com.custoking.ims.schoolcoreservice.catalog.domain.AwardsWorkbookParser.MAX_BYTES)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"The workbook must be 10 MB or smaller");
        return forms.previewAwardsWorkbook(category,orderId,schoolId,file.getBytes(),file.getOriginalFilename());
    }

    @PostMapping(value = "/{id}/workbook-preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public NotebookOrderWorkbookParser.Preview previewNotebookWorkbook(
            @RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
            @PathVariable String id, @RequestParam MultipartFile file) throws IOException {
        requireToken(token, "order:update");
        Object orderNumber = forms.trackerSummary(id).get("orderNumber");
        if (file.getSize() > NotebookOrderWorkbookParser.MAX_WORKBOOK_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The workbook must be 10 MB or smaller");
        }
        try {
            return workbookParser.parse(file.getBytes(), file.getOriginalFilename(), id, orderNumber == null ? null : String.valueOf(orderNumber));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @GetMapping("/{id}/assets")
    public List<Map<String, Object>> assets(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                           @PathVariable String id) {
        requireToken(token, "order:read");
        return forms.assetHistory(id);
    }

    @PostMapping(value = "/{id}/assets", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> upload(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                      @PathVariable String id, @RequestParam String assetKind,
                                      @RequestParam MultipartFile file,
                                      @RequestHeader(value="X-Workflow-Revision",required=false)java.util.UUID revision) throws IOException {
        requireToken(token, "order:update");
        if (file.getSize() > com.custoking.ims.schoolcoreservice.infrastructure.CatalogOrderAssetStorage.ABSOLUTE_MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Upload a file of 25 MB or smaller");
        }
        return revision==null?forms.upload(id,assetKind,file.getBytes(),file.getOriginalFilename()):forms.upload(id,assetKind,file.getBytes(),file.getOriginalFilename(),revision);
    }
    public Map<String,Object> upload(String token,String id,String assetKind,MultipartFile file)throws IOException{return upload(token,id,assetKind,file,null);}

    /** A distinct route makes old deployments refuse line uploads rather than replace a shared design. */
    @PostMapping(value="/{id}/design-revisions", consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String,Object> reviseDesign(@RequestHeader(value="X-Catalog-Service-Token",required=false) String token,
            @PathVariable String id,@RequestParam java.util.UUID requestId,@RequestParam long expectedVersion,
            @RequestParam(required=false) Long replacesAssetId,@RequestParam(required=false) java.util.UUID lineKey,
            @RequestParam String assetKind,@RequestParam(required=false) String reason,@RequestParam MultipartFile file,
            @RequestParam(required=false) java.util.UUID workflowRevision) throws IOException {
        requireToken(token,"order:update");
        if(file.getSize()>com.custoking.ims.schoolcoreservice.infrastructure.CatalogOrderAssetStorage.ABSOLUTE_MAX_BYTES)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Upload a file of 25 MB or smaller");
        return forms.reviseDesign(id,requestId,expectedVersion,replacesAssetId,lineKey,assetKind,reason,file.getBytes(),file.getOriginalFilename(),workflowRevision);
    }

    @PostMapping(value="/{id}/lines/{lineKey}/design", consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String,Object> uploadLineDesign(@RequestHeader(value="X-Catalog-Service-Token",required=false) String token,
                                               @PathVariable String id, @PathVariable java.util.UUID lineKey,
                                               @RequestParam MultipartFile file) throws IOException {
        requireToken(token,"order:update");
        if (file.getSize() > com.custoking.ims.schoolcoreservice.infrastructure.CatalogOrderAssetStorage.ABSOLUTE_MAX_BYTES) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Upload a file of 25 MB or smaller");
        return forms.upload(id,"DESIGN",file.getBytes(),file.getOriginalFilename(),null,lineKey);
    }


    @DeleteMapping("/{id}/assets/{assetId}")
    public ResponseEntity<Void> remove(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                       @PathVariable String id,@PathVariable long assetId,
                                       @RequestHeader(value="X-Workflow-Revision",required=false)java.util.UUID revision) {
        requireToken(token, "order:update");
        if(revision==null)forms.removeAsset(id,assetId);else forms.removeAsset(id,assetId,revision);
        return ResponseEntity.noContent().build();
    }
    public ResponseEntity<Void> remove(String token,String id,long assetId){return remove(token,id,assetId,null);}

    @GetMapping("/{id}/assets/{assetId}/content")
    public ResponseEntity<byte[]> content(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                          @PathVariable String id, @PathVariable long assetId) {
        requireToken(token, "order:read");
        var content = forms.content(id, assetId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(content.contentType()))
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "sandbox")
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(content.filename()).build().toString())
                .body(content.bytes());
    }

    /**
     * The CK id of an order people know by its number (design D14), for a pasted number. Matched case-insensitively, and
     * only among the orders the caller may read: any other number is not found.
     */
    @GetMapping("/by-number/{orderNumber}")
    public Map<String, Object> byNumber(@RequestHeader(value = "X-Catalog-Service-Token", required = false) String token,
                                        @PathVariable String orderNumber) {
        requireToken(token, "order:read");
        return forms.orderByNumber(orderNumber);
    }

    /** The order as the order screen reads it, with its order number and current workflow step for the headline. */
    private Map<String, Object> detailResponse(String id) {
        Map<String, Object> result = forms.detail(id);
        CatalogReadRepository.CatalogOrderRow order = orders.order(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));
        result.put("order", order);
        return result;
    }

    private void requireToken(String supplied, String permission) {
        if (token.isBlank() || !token.equals(supplied)) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "invalid catalog service token");
        if (permission != null) TenantScope.requirePermissionIfAuthenticated(permission);
    }
}
