package com.custoking.ims.schoolcoreservice.api;

import com.custoking.ims.schoolcoreservice.api.dto.ConfirmImportRequest;
import com.custoking.ims.schoolcoreservice.api.dto.CreateStudentRequest;
import com.custoking.ims.schoolcoreservice.api.dto.InitiateIdCardReviewRequest;
import com.custoking.ims.schoolcoreservice.api.dto.InitiateFullNameReviewRequest;
import com.custoking.ims.schoolcoreservice.api.dto.PreviewImportRequest;
import com.custoking.ims.schoolcoreservice.infrastructure.ImageFetchException;
import com.custoking.ims.schoolcoreservice.infrastructure.ImageUrlFetcher;
import com.custoking.ims.schoolcoreservice.persistence.CampaignCompletedException;
import com.custoking.ims.schoolcoreservice.persistence.StudentNotFoundException;
import com.custoking.ims.schoolcoreservice.persistence.StudentReadRepository;
import com.custoking.ims.schoolcoreservice.application.StudentCommands;
import com.custoking.ims.schoolcoreservice.persistence.StudentReadRepository.StudentRow;
import com.custoking.ims.schoolcoreservice.security.ModuleEntitlementGuard;
import com.custoking.ims.schoolcoreservice.security.TenantContext;
import com.custoking.ims.schoolcoreservice.security.TenantScope;
import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.CacheControl;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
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
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@RestController
@RequestMapping("/api/v1/students")
public class StudentReadController {

    private static final String DELETE_CONFIRMATION_HEADER = "X-Student-Delete-Confirmation";
    private final StudentReadRepository students;
    private final StudentCommands commands;
    private final ImageUrlFetcher fetcher;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final String readToken;
    private final ModuleEntitlementGuard moduleGuard;

    @Autowired
    public StudentReadController(
            StudentReadRepository students,
            StudentCommands commands,
            ImageUrlFetcher fetcher,
            ModuleEntitlementGuard moduleGuard,
            @Value("${student.read-token:}") String readToken) {
        this.students = students;
        this.commands = commands;
        this.fetcher = fetcher;
        this.moduleGuard = moduleGuard;
        this.readToken = readToken == null ? "" : readToken.trim();
    }

    /** Standalone controller fixtures; deployed requests use the injected command proxy above. */
    public StudentReadController(
            StudentReadRepository students,
            ImageUrlFetcher fetcher,
            ModuleEntitlementGuard moduleGuard,
            @Value("${student.read-token:}") String readToken) {
        this(students, new StudentCommands(students), fetcher, moduleGuard, readToken);
    }

    public StudentReadController(
            StudentReadRepository students,
            ImageUrlFetcher fetcher,
            @Value("${student.read-token:}") String readToken) {
        this(students, fetcher, null, readToken);
    }

    // The Students workspace grid + its class/section filter dropdowns consume this response's
    // {items, filters:{classes,sections,feeStatuses}, ...}. The frontend sends class/section/feeStatus.
    @ModelAttribute
    public void preventStudentResponseCaching(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
        response.addHeader(HttpHeaders.VARY, HttpHeaders.AUTHORIZATION);
    }

    @GetMapping
    public Map<String, Object> list(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @RequestParam(required = false) Long schoolId,
            @RequestParam(name = "class", required = false) String className,
            @RequestParam(name = "section", required = false) String sectionName,
            @RequestParam(required = false) String feeStatus,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "500") int size) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:read");
        Long scope = TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(scope);
        String query = searchQuery(q, search);
        if (StringUtils.hasText(query)) {
            return students.workspaceStudents(scope, className, sectionName, feeStatus, query, page, size);
        }
        return students.workspaceStudents(scope, className, sectionName, feeStatus, page, size);
    }

    @GetMapping("/roster")
    public List<StudentRow> roster(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @RequestParam String classId,
            @RequestParam String sectionId,
            @RequestParam(required = false) Long schoolId,
            @RequestParam(defaultValue = "500") int limit) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:read");
        Long scope = TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(scope);
        return students.list(scope, classId, sectionId, limit);
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable Long id,
            @RequestBody Map<String, Object> request) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:update");
        Map<String, Object> body = new HashMap<>(request);
        applyResolvedSchool(body);
        requireStudentModule(longValue(body.get("schoolId")));
        // The existing repository validates required profile/placement fields and
        // stamps updatedBy from TenantContext; photo object keys are not writable here.
        try { return commands.updateStudent(id, body); }
        catch (SecurityException ex) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, ex.getMessage(), ex);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @GetMapping("/{id}")
    public StudentRow get(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable Long id) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:read");
        Long schoolId = studentSchoolId(id);
        TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(schoolId);
        return students.find(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "student not found"));
    }

    @GetMapping("/workspace")
    public Map<String, Object> workspaceStudents(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @RequestParam Long schoolId,
            @RequestParam(required = false) String className,
            @RequestParam(required = false) String sectionName,
            @RequestParam(required = false) String feeStatus,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "500") int size) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:read");
        Long scope = TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(scope);
        String query = searchQuery(q, search);
        if (StringUtils.hasText(query)) {
            return students.workspaceStudents(scope, className, sectionName, feeStatus, query, page, size);
        }
        return students.workspaceStudents(scope, className, sectionName, feeStatus, page, size);
    }

    private String searchQuery(String q, String search) {
        return StringUtils.hasText(q) ? q.trim() : (StringUtils.hasText(search) ? search.trim() : "");
    }

    @GetMapping("/{id}/workspace")
    public Map<String, Object> workspaceStudent(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable Long id) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:read");
        Long schoolId = studentSchoolId(id);
        TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(schoolId);
        return execute(() -> students.workspaceStudentDetail(id));
    }

    @GetMapping("/{id}/photo/content")
    public ResponseEntity<byte[]> studentPhotoContent(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable Long id) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:read");
        Long schoolId = studentSchoolId(id);
        TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(schoolId);
        return students.studentPhotoContent(id)
                .map(photo -> ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType(photo.contentType()))
                        .cacheControl(CacheControl.noStore())
                        .header(HttpHeaders.VARY, "Authorization")
                        .body(photo.data()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "student photo not found"));
    }

    @PostMapping
    public Map<String, Object> create(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @Valid @RequestBody CreateStudentRequest req) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:create");
        Map<String, Object> params = new HashMap<>();
        params.put("admissionNumber", req.admissionNumber());
        params.put("admissionNo", req.admissionNumber());
        params.put("fullName", req.fullName());
        params.put("schoolId", req.schoolId());
        if (req.classId() != null) params.put("classId", req.classId());
        if (req.sectionId() != null) params.put("sectionId", req.sectionId());
        if (req.gradeLevel() != null) params.put("gradeLevel", req.gradeLevel());
        if (req.className() != null) params.put("className", req.className());
        if (req.sectionName() != null) params.put("sectionName", req.sectionName());
        if (req.rollNo() != null) params.put("rollNo", req.rollNo());
        if (req.boardRegistrationNumber() != null) params.put("boardRegistrationNumber", req.boardRegistrationNumber());
        if (req.dateOfBirth() != null) params.put("dateOfBirth", req.dateOfBirth());
        if (req.admissionDate() != null) params.put("admissionDate", req.admissionDate());
        if (req.gender() != null) params.put("gender", req.gender());
        if (req.fatherName() != null) params.put("fatherName", req.fatherName());
        if (req.fatherContactNumber() != null) params.put("fatherContactNumber", req.fatherContactNumber());
        if (req.fatherContact() != null) params.put("fatherContact", req.fatherContact());
        if (req.motherName() != null) params.put("motherName", req.motherName());
        if (req.phone() != null) params.put("phone", req.phone());
        if (req.houseNumber() != null) params.put("houseNumber", req.houseNumber());
        if (req.street() != null) params.put("street", req.street());
        if (req.locality() != null) params.put("locality", req.locality());
        if (req.city() != null) params.put("city", req.city());
        if (req.state() != null) params.put("state", req.state());
        if (req.pinCode() != null) params.put("pinCode", req.pinCode());
        if (req.address() != null) params.put("address", req.address());
        // A non-URL photo_url is a private bucket object key that only the upload paths may assign;
        // accepting one here would let a caller point a student at any object in the bucket.
        if (req.photoUrl() != null && req.photoUrl().matches("(?i)^https?://.*")) params.put("photoUrl", req.photoUrl());
        applyResolvedSchool(params);
        requireStudentModule(longValue(params.get("schoolId")));
        return execute(() -> commands.createStudent(params));
    }

    @PostMapping("/{id}/photo")
    public Map<String, Object> attachPhoto(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable Long id,
            @RequestParam("file") MultipartFile file) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:update");
        Long schoolId = studentSchoolId(id);
        TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(schoolId);
        byte[] data;
        try {
            data = file.getBytes();
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not read the uploaded photo", ex);
        }
        return execute(() -> commands.attachPhoto(id, data, file.getContentType()));
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable Long id,
            @RequestHeader(value = DELETE_CONFIRMATION_HEADER, required = false) String encodedConfirmation) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:delete");
        Long schoolId = studentSchoolId(id);
        TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(schoolId);
        String confirmation = decodeDeleteConfirmation(encodedConfirmation);
        return commands.deleteStudent(id, confirmation);
    }

    @GetMapping("/{id}/history")
    public Map<String, Object> history(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable Long id) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:read");
        Long schoolId = studentSchoolId(id);
        TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(schoolId);
        return execute(() -> students.studentHistory(id));
    }

    @PostMapping("/{id}/photo-from-url")
    public ResponseEntity<Map<String, Object>> attachPhotoFromUrl(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable Long id,
            @RequestBody Map<String, Object> body) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:update");
        Long schoolId = studentSchoolId(id);
        TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(schoolId);
        String url = body.get("url") == null ? "" : String.valueOf(body.get("url"));
        try {
            ImageUrlFetcher.FetchedImage img = fetcher.fetch(url);
            return ResponseEntity.ok(execute(() -> commands.attachPhoto(id, img.data(), img.contentType())));
        } catch (ImageFetchException ex) {
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(Map.of("reason", ex.reason(), "ok", false));
        }
    }

    @PostMapping("/imports/preview")
    public Map<String, Object> previewImport(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @Valid @RequestBody PreviewImportRequest req) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:import");
        Map<String, Object> params = new HashMap<>();
        if (req.schoolId() != null) params.put("schoolId", req.schoolId());
        if (req.rows() != null) params.put("rows", req.rows());
        applyResolvedSchool(params);
        requireStudentModule(longValue(params.get("schoolId")));
        return execute(() -> commands.previewImport(params));
    }

    @PostMapping("/import/preview")
    public Map<String, Object> previewLegacyImport(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @Valid @RequestBody PreviewImportRequest req) {
        return previewImport(token, req);
    }

    @PostMapping(value = "/import/upload-preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> previewImportWithFile(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @RequestParam("file") MultipartFile file,
            @RequestParam("rowsJson") String rowsJson,
            @RequestParam(required = false) Long schoolId) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:import");
        if (file.getSize() > 10L * 1024L * 1024L) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Maximum file size is 10 MB");
        }
        if (rowsJson == null || rowsJson.length() > 2 * 1024 * 1024)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Import row data exceeds the size limit");
        List<Map<String, Object>> rows;
        try {
            rows = objectMapper.readValue(rowsJson, new TypeReference<>() {});
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not parse import rows", ex);
        }
        byte[] data;
        try {
            data = file.getBytes();
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not read the uploaded file", ex);
        }
        Map<String, Object> params = new HashMap<>();
        if (schoolId != null) params.put("schoolId", schoolId);
        params.put("rows", rows);
        params.put("originalFileName", file.getOriginalFilename());
        params.put("originalFileContentType", file.getContentType());
        params.put("originalFileSize", file.getSize());
        params.put("originalFileBytes", data);
        applyResolvedSchool(params);
        requireStudentModule(longValue(params.get("schoolId")));
        return execute(() -> commands.previewImport(params));
    }

    @PostMapping("/imports/confirm")
    public Map<String, Object> confirmImport(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @Valid @RequestBody ConfirmImportRequest req) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:import");
        Map<String, Object> params = new HashMap<>();
        params.put("fileToken", req.fileToken());
        if (req.schoolId() != null) params.put("schoolId", req.schoolId());
        applyResolvedSchool(params);
        requireStudentModule(longValue(params.get("schoolId")));
        return execute(() -> commands.confirmImport(params));
    }

    @PostMapping("/import/confirm")
    public Map<String, Object> confirmLegacyImport(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @Valid @RequestBody ConfirmImportRequest req) {
        return confirmImport(token, req);
    }

    @GetMapping("/imports/status/{jobId}")
    public Map<String, Object> importStatus(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable String jobId) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:import");
        Long scope = TenantContext.get().isOperatorSuperAdmin() ? null : TenantContext.get().schoolId();
        requireStudentModule(scope);
        return execute(() -> students.importStatus(jobId, scope));
    }

    @GetMapping("/import/status/{jobId}")
    public Map<String, Object> legacyImportStatus(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable String jobId) {
        return importStatus(token, jobId);
    }

    @GetMapping(value = "/import/template", produces = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    public ResponseEntity<byte[]> legacyImportTemplate(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:import");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=student-import-template.xlsx")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(importTemplateWorkbook());
    }

    @PostMapping("/promotion-batches")
    public Map<String, Object> createPromotionBatch(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @RequestBody Map<String, Object> request) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:update");
        Map<String, Object> params = new HashMap<>(request);
        applyResolvedSchool(params);
        requireStudentModule(longValue(params.get("schoolId")));
        return execute(() -> commands.createPromotionBatch(params));
    }

    @GetMapping("/promotion-batches/{batchId}")
    public Map<String, Object> promotionBatch(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable String batchId) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:read");
        Map<String, Object> batch = execute(() -> students.promotionBatchDetail(batchId));
        TenantScope.resolveSchoolId(batch.get("schoolId") instanceof Number n ? n.longValue() : null);
        requireStudentModule(batch.get("schoolId") instanceof Number n ? n.longValue() : null);
        return batch;
    }

    @PatchMapping("/promotion-batches/{batchId}/items/{itemId}")
    public Map<String, Object> updatePromotionBatchItem(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable String batchId,
            @PathVariable String itemId,
            @RequestBody Map<String, Object> request) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:update");
        Map<String, Object> batch = execute(() -> students.promotionBatchDetail(batchId));
        TenantScope.resolveSchoolId(batch.get("schoolId") instanceof Number n ? n.longValue() : null);
        requireStudentModule(batch.get("schoolId") instanceof Number n ? n.longValue() : null);
        return execute(() -> commands.updatePromotionBatchItem(batchId, itemId, request));
    }

    @PostMapping("/promotion-batches/{batchId}/apply")
    public Map<String, Object> applyPromotionBatch(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable String batchId) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:update");
        Map<String, Object> batch = execute(() -> students.promotionBatchDetail(batchId));
        TenantScope.resolveSchoolId(batch.get("schoolId") instanceof Number n ? n.longValue() : null);
        requireStudentModule(batch.get("schoolId") instanceof Number n ? n.longValue() : null);
        return execute(() -> commands.applyPromotionBatch(batchId));
    }

    @PostMapping("/reviews/id-card/initiate")
    public Map<String, Object> initiateIdCardReview(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @Valid @RequestBody InitiateIdCardReviewRequest req) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:update");
        Map<String, Object> params = new HashMap<>();
        params.put("schoolId", req.schoolId());
        params.put("actorId", TenantContext.get().userId());
        params.put("dueDate", req.dueDate());
        params.put("classIds", req.classIds());
        params.put("sectionIds", req.sectionIds());
        params.put("assignedToUserId", req.assignedToUserId());
        applyResolvedSchool(params);
        requireStudentModule(longValue(params.get("schoolId")));
        return execute(() -> commands.initiateIdCardReview(params));
    }

    @GetMapping("/reviews/id-card/status")
    public Map<String, Object> idCardReviewStatus(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @RequestParam Long schoolId) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:read");
        Long scope = TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(scope);
        return students.idCardReviewStatus(scope);
    }

    @PostMapping("/reviews/full-name/initiate")
    public Map<String, Object> initiateFullNameVerification(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @Valid @RequestBody InitiateFullNameReviewRequest req) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:update");
        Map<String, Object> params = new HashMap<>();
        params.put("schoolId", req.schoolId());
        params.put("actorId", TenantContext.get().userId());
        params.put("dueDate", req.dueDate());
        params.put("verifier", req.verifier());
        params.put("classIds", req.classIds());
        params.put("sectionIds", req.sectionIds());
        applyResolvedSchool(params);
        requireStudentModule(longValue(params.get("schoolId")));
        return execute(() -> commands.initiateFullNameVerification(params));
    }

    @GetMapping("/reviews/full-name/status")
    public Map<String, Object> fullNameVerificationStatus(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @RequestParam Long schoolId) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:read");
        Long scope = TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(scope);
        return students.fullNameVerificationStatus(scope);
    }

    @PostMapping("/reviews/profile/initiate")
    public Map<String, Object> initiateProfileVerification(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @RequestBody Map<String, Object> req) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:update");
        Map<String, Object> params = req == null ? new HashMap<>() : new HashMap<>(req);
        params.put("actorId", TenantContext.get().userId());
        applyResolvedSchool(params);
        requireStudentModule(longValue(params.get("schoolId")));
        return execute(() -> commands.initiateProfileVerification(params));
    }

    @GetMapping("/reviews/profile/status")
    public Map<String, Object> profileVerificationStatus(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @RequestParam Long schoolId) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:read");
        Long scope = TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(scope);
        return students.profileVerificationStatus(scope);
    }

    @PostMapping("/reviews/photo/initiate")
    public Map<String, Object> initiatePhotoVerification(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @RequestBody Map<String, Object> req) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:update");
        Map<String, Object> params = req == null ? new HashMap<>() : new HashMap<>(req);
        params.put("actorId", TenantContext.get().userId());
        applyResolvedSchool(params);
        requireStudentModule(longValue(params.get("schoolId")));
        return execute(() -> commands.initiatePhotoVerification(params));
    }

    @GetMapping("/reviews/photo/status")
    public Map<String, Object> photoVerificationStatus(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @RequestParam Long schoolId) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:read");
        Long scope = TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(scope);
        return students.photoVerificationStatus(scope);
    }

    @GetMapping("/{id}/verification")
    public Map<String, Object> studentVerificationSummary(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable Long id) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:read");
        Long schoolId = studentSchoolId(id);
        Long scope = TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(scope);
        return execute(() -> students.studentVerificationSummary(id, scope));
    }

    @PostMapping("/{id}/verification/profile/verify")
    public Map<String, Object> verifyStudentProfile(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable Long id) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:update");
        Long schoolId = studentSchoolId(id);
        Long scope = TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(scope);
        Long actorId = TenantContext.get().userId();
        return execute(() -> commands.verifyStudentProfile(id, scope, actorId));
    }

    @PostMapping("/{id}/verification/photo/verify")
    public Map<String, Object> verifyStudentPhoto(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable Long id) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:update");
        Long schoolId = studentSchoolId(id);
        Long scope = TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(scope);
        Long actorId = TenantContext.get().userId();
        return execute(() -> commands.verifyStudentPhoto(id, scope, actorId));
    }

    @PostMapping("/reviews/items/{itemId}")
    public Map<String, Object> updateReviewItem(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable String itemId,
            @RequestBody Map<String, Object> request) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:update");
        Long itemSchool = students.schoolIdForReviewItem(itemId);
        TenantScope.resolveSchoolId(itemSchool);
        requireStudentModule(itemSchool);
        Map<String, Object> params = new HashMap<>(request);
        params.put("schoolId", itemSchool);
        return execute(() -> commands.updateReviewItem(itemId, params));
    }

    @PostMapping("/reviews/items/{itemId}/full-name-verification")
    public Map<String, Object> verifyFullName(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable String itemId,
            @RequestBody Map<String, Object> request) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:update");
        Long itemSchool = students.schoolIdForReviewItem(itemId);
        TenantScope.resolveSchoolId(itemSchool);
        requireStudentModule(itemSchool);
        Map<String, Object> params = new HashMap<>(request);
        params.put("schoolId", itemSchool);
        return execute(() -> commands.verifyFullName(itemId, params));
    }

    @PostMapping("/review-campaigns/{campaignId}/complete")
    public Map<String, Object> completeCampaign(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable String campaignId) {
        requireToken(token, "student:write");
        TenantScope.requirePermissionIfAuthenticated("student:update");
        Long campaignSchool = students.schoolIdForCampaign(campaignId);
        TenantScope.resolveSchoolId(campaignSchool);
        requireStudentModule(campaignSchool);
        Long actorId = TenantContext.get().userId();
        return execute(() -> commands.completeCampaign(campaignId, actorId));
    }

    @GetMapping("/imports/batches")
    public Object importBatches(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @RequestParam(defaultValue = "100") int limit) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:import");
        Long scope = TenantContext.get().isOperatorSuperAdmin() ? null : TenantContext.get().schoolId();
        requireStudentModule(scope);
        return students.importBatches(scope, limit);
    }

    @GetMapping("/imports/rows")
    public Object importRows(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @RequestParam(required = false) String batchId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "100") int limit) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:import");
        Long scope = TenantContext.get().isOperatorSuperAdmin() ? null : TenantContext.get().schoolId();
        requireStudentModule(scope);
        return students.importRows(scope, batchId, status, limit);
    }

    @GetMapping("/imports/usage")
    public Object importUsage(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(defaultValue = "5000") int limit) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:import");
        Long scope = TenantContext.get().isOperatorSuperAdmin() ? null : TenantContext.get().schoolId();
        requireStudentModule(scope);
        return students.importUsageDaily(scope, days, limit);
    }

    @GetMapping("/review-campaigns")
    public Object reviewCampaigns(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @RequestParam(required = false) Long schoolId,
            @RequestParam(required = false) String reviewType,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "100") int limit) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:read");
        Long scope = TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(scope);
        return students.reviewCampaigns(scope, reviewType, status, limit);
    }

    @GetMapping("/review-items")
    public Object reviewItems(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @RequestParam(required = false) String campaignId,
            @RequestParam(required = false) Long schoolId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "100") int limit) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:read");
        Long scope = TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(scope);
        return students.reviewItems(campaignId, scope, status, limit);
    }

    @GetMapping("/review-campaigns/{campaignId}/items")
    public Map<String, Object> campaignReviewItems(
            @RequestHeader(value = "X-Student-Service-Token", required = false) String token,
            @PathVariable String campaignId,
            // Optional + resolved from JWT scope for admins (consistent with the sibling
            // /review-campaigns and /review-items endpoints); required=true previously 400'd every call.
            @RequestParam(required = false) Long schoolId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String classId,
            @RequestParam(required = false) String sectionId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        requireToken(token, "student:read");
        TenantScope.requirePermissionIfAuthenticated("student:read");
        Long scope = TenantScope.resolveSchoolId(schoolId);
        requireStudentModule(scope);
        return students.campaignReviewItems(scope, campaignId, status, classId, sectionId, page, size);
    }

    private void requireStudentModule(Long schoolId) {
        if (moduleGuard != null) {
            moduleGuard.requireModuleEnabled(schoolId, "STUDENTS");
        }
    }

    private Long studentSchoolId(Long id) {
        try {
            return students.schoolIdForStudent(id);
        } catch (StudentNotFoundException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "student not found", ex);
        }
    }

    private String decodeDeleteConfirmation(String encodedConfirmation) {
        if (!StringUtils.hasText(encodedConfirmation)) {
            throw new IllegalArgumentException("Admission number confirmation is required");
        }
        try {
            return URLDecoder.decode(encodedConfirmation.trim(), StandardCharsets.UTF_8).trim();
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Admission number confirmation is invalid", ex);
        }
    }

    private Long longValue(Object value) {
        if (value == null || String.valueOf(value).isBlank()) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        return Long.parseLong(String.valueOf(value));
    }

    private void applyResolvedSchool(Map<String, Object> request) {
        Long requested;
        if (request.get("schoolId") == null) {
            requested = null;
        } else {
            try {
                requested = Long.valueOf(String.valueOf(request.get("schoolId")));
            } catch (NumberFormatException ex) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid schoolId");
            }
        }
        request.put("schoolId", TenantScope.resolveSchoolId(requested));
    }

    private void requireToken(String token, String requiredScope) {
        if (!StringUtils.hasText(requiredScope)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "missing internal route scope" );
        }
        if (!StringUtils.hasText(readToken) || !readToken.equals(token)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "invalid student service token");
        }
    }

    private static byte[] importTemplateWorkbook() {
        List<List<String>> rows = List.of(
                List.of("Name", "Class", "Section", "AdmissionNo", "DateOfBirth", "AdmissionDate", "Gender",
                        "FatherName", "Phone", "HouseNumber", "Street", "Locality", "City", "State",
                        "PostalCode", "Address", "BoardRegistrationNo", "Photo", "PhotoUrl"),
                List.of("Aryan Mehta", "9", "B", "ADM-1001", "2010-05-12", "2024-04-01", "Male",
                        "R. Mehta", "9876543210", "17-8-547", "Main Road", "Shah Colony",
                        "Hyderabad", "Telangana", "500024", "", "BRN1001", "",
                        "https://school.example/photos/ADM-1001.jpg"));
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
                writeZipEntry(zip, "[Content_Types].xml", """
                        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                          <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                          <Default Extension="xml" ContentType="application/xml"/>
                          <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                          <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                          <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
                        </Types>
                        """);
                writeZipEntry(zip, "_rels/.rels", """
                        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                        </Relationships>
                        """);
                writeZipEntry(zip, "xl/_rels/workbook.xml.rels", """
                        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                          <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
                        </Relationships>
                        """);
                writeZipEntry(zip, "xl/workbook.xml", """
                        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                        <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                                  xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                          <sheets><sheet name="Students" sheetId="1" r:id="rId1"/></sheets>
                        </workbook>
                        """);
                writeZipEntry(zip, "xl/styles.xml", """
                        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                        <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                          <fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts>
                          <fills count="1"><fill><patternFill patternType="none"/></fill></fills>
                          <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
                          <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
                          <cellXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/></cellXfs>
                        </styleSheet>
                        """);
                writeZipEntry(zip, "xl/worksheets/sheet1.xml", worksheetXml(rows));
            }
            return out.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static void writeZipEntry(ZipOutputStream zip, String name, String body) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(body.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String worksheetXml(List<List<String>> rows) {
        StringBuilder sheet = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                """);
        for (int r = 0; r < rows.size(); r++) {
            sheet.append("    <row r=\"").append(r + 1).append("\">");
            for (int c = 0; c < rows.get(r).size(); c++) {
                String ref = columnName(c + 1) + (r + 1);
                sheet.append("<c r=\"").append(ref).append("\" t=\"inlineStr\"><is><t>")
                        .append(xmlEscape(rows.get(r).get(c)))
                        .append("</t></is></c>");
            }
            sheet.append("</row>\n");
        }
        sheet.append("  </sheetData>\n</worksheet>\n");
        return sheet.toString();
    }

    private static String columnName(int index) {
        StringBuilder name = new StringBuilder();
        int value = index;
        while (value > 0) {
            value--;
            name.insert(0, (char) ('A' + (value % 26)));
            value /= 26;
        }
        return name.toString();
    }

    private static String xmlEscape(String value) {
        return value == null ? "" : value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    private Map<String, Object> execute(Command command) {
        try {
            return command.run();
        } catch (CampaignCompletedException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, ex.getMessage(), ex);
        } catch (StudentNotFoundException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage(), ex);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    private interface Command {
        Map<String, Object> run();
    }

    public record StudentListResponse(List<StudentRow> content, long totalElements) {
    }
}

