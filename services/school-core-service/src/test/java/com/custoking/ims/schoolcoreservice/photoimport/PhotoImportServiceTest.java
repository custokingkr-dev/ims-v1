package com.custoking.ims.schoolcoreservice.photoimport;

import com.custoking.ims.schoolcoreservice.infrastructure.StudentPhotoStorage;
import com.custoking.ims.schoolcoreservice.photoimport.GoogleDrivePhotoImportClient.DriveFile;
import com.custoking.ims.schoolcoreservice.photoimport.PhotoImportRepository.Batch;
import com.custoking.ims.schoolcoreservice.photoimport.PhotoImportRepository.ImportRow;
import com.custoking.ims.schoolcoreservice.photoimport.PhotoImportRepository.RecoveryPreparation;
import com.custoking.ims.schoolcoreservice.photoimport.PhotoImportRepository.RecoveryProgress;
import com.custoking.ims.schoolcoreservice.photoimport.PhotoImportRepository.RecoveryResult;
import com.custoking.ims.schoolcoreservice.photoimport.PhotoImportRepository.RecoveryTarget;
import com.custoking.ims.schoolcoreservice.photoimport.PhotoImportRepository.RowInput;
import com.custoking.ims.schoolcoreservice.security.TenantContext;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import javax.imageio.ImageIO;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PhotoImportServiceTest {
    private final PhotoImportRepository repository = mock(PhotoImportRepository.class);
    private final GoogleDrivePhotoImportClient drive = mock(GoogleDrivePhotoImportClient.class);
    private final PhotoImportWorkbookParser parser = mock(PhotoImportWorkbookParser.class);
    private final StudentPhotoStorage storage = mock(StudentPhotoStorage.class);
    private final DriveFolderProvisioningService folderProvisioning = mock(DriveFolderProvisioningService.class);
    private final PhotoImportService service =
            new PhotoImportService(repository, drive, parser, storage, folderProvisioning);

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void createUsesProvisionedFolderWhenNoDriveLinkIsSupplied() {
        long schoolId = 7L;
        TenantContext.set(new TenantContext(
                42L,
                "operations@example.com",
                "OPERATOR_SUPERADMIN",
                null,
                null,
                Set.of(schoolId),
                Set.of("student:photo-import")));
        var managed = new DriveFolderProvisioningService.ProvisioningResult(
                schoolId,
                "11111111-1111-4111-8111-111111111111",
                "Green Valley School",
                "GVS",
                "ay_2026_27",
                "2026-27",
                "READY",
                "intake-folder",
                "Student Photo Intake",
                "https://drive.google.com/drive/folders/intake-folder",
                null);
        Batch created = batch(UUID.randomUUID(), schoolId, "DRAFT", 0);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(folderProvisioning.isConfigured()).thenReturn(true);
        when(folderProvisioning.ensureForSchool(schoolId)).thenReturn(managed);
        when(drive.readFolder("intake-folder"))
                .thenReturn(new GoogleDrivePhotoImportClient.DriveFolder("intake-folder", "Student Photo Intake"));
        when(repository.createBatch(
                schoolId, "ay_2026_27", "intake-folder", "Student Photo Intake", 42L))
                .thenReturn(created);

        Batch result = service.create(schoolId, "ay_2026_27", null);

        assertThat(result).isSameAs(created);
        verify(folderProvisioning).ensureForSchool(schoolId);
        verify(drive).readFolder("intake-folder");
    }

    @Test
    void rejectsAlternateDriveFolderWhenManagedSchoolYearBindingIsEnabled() {
        long schoolId = 7L;
        TenantContext.set(new TenantContext(
                42L,
                "operations@example.com",
                "OPERATOR_SUPERADMIN",
                null,
                null,
                Set.of(schoolId),
                Set.of("student:photo-import")));
        var managed = new DriveFolderProvisioningService.ProvisioningResult(
                schoolId,
                "11111111-1111-4111-8111-111111111111",
                "Green Valley School",
                "GVS",
                "ay_2026_27",
                "2026-27",
                "READY",
                "managed-folder",
                "Student Photo Intake",
                "https://drive.google.com/drive/folders/managed-folder",
                null);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(folderProvisioning.isConfigured()).thenReturn(true);
        when(folderProvisioning.ensureForSchool(schoolId)).thenReturn(managed);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.create(
                        schoolId,
                        "ay_2026_27",
                        "https://drive.google.com/drive/folders/foreign-folder"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("managed Drive intake folder");

        verify(drive, never()).readFolder("foreign-folder");
        verify(repository, never()).createBatch(
                anyLong(), any(), any(), any(), any());
    }

    @Test
    void rejectsStaleAcademicYearBeforeBindingManagedDriveFolder() {
        long schoolId = 7L;
        TenantContext.set(new TenantContext(
                42L,
                "operations@example.com",
                "OPERATOR_SUPERADMIN",
                null,
                null,
                Set.of(schoolId),
                Set.of("student:photo-import")));
        var managed = new DriveFolderProvisioningService.ProvisioningResult(
                schoolId,
                "11111111-1111-4111-8111-111111111111",
                "Green Valley School",
                "GVS",
                "ay_2026_27",
                "2026-27",
                "READY",
                "managed-folder",
                "Student Photo Intake",
                "https://drive.google.com/drive/folders/managed-folder",
                null);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(folderProvisioning.isConfigured()).thenReturn(true);
        when(folderProvisioning.ensureForSchool(schoolId)).thenReturn(managed);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.create(
                        schoolId, "ay_2025_26", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no longer current");

        verify(drive, never()).readFolder(any());
        verify(repository, never()).createBatch(
                anyLong(), any(), any(), any(), any());
    }

    @Test
    void flagsImagesOverImportSourceLimitDuringScanBeforeStudentLookup() {
        UUID batchId = UUID.randomUUID();
        long schoolId = 7L;
        TenantContext.set(new TenantContext(
                42L,
                "operations@example.com",
                "OPERATOR_SUPERADMIN",
                null,
                null,
                Set.of(schoolId),
                Set.of("student:photo-import")));
        Batch draft = batch(batchId, schoolId, "DRAFT", 0);
        Batch review = batch(batchId, schoolId, "REVIEW", 0);
        byte[] workbookBytes = new byte[]{1};
        DriveFile workbook = new DriveFile(
                "workbook-file", "mapping.csv", "text/csv",
                100L, "workbook-checksum", sha256(workbookBytes), "2026-07-31T00:00:00Z");
        DriveFile oversized = new DriveFile(
                "photo-file", "DSC5236.jpg", "image/jpeg",
                21L * 1024 * 1024, "photo-checksum", sha256("oversized"),
                "2026-07-31T00:00:00Z");
        var parsed = new PhotoImportWorkbookParser.ParsedWorkbook(
                "Sheet1",
                List.of(new PhotoImportWorkbookParser.WorkbookRow(
                        2, "ADM-1", "Student One", "I", "A", "5236")),
                List.of("AdmissionNo", "Name", "Class", "Section", "ImageNo"));
        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(draft);
        when(drive.listFiles("folder-1")).thenReturn(List.of(workbook, oversized));
        when(drive.download(workbook, PhotoImportWorkbookParser.MAX_WORKBOOK_BYTES))
                .thenReturn(workbookBytes);
        when(parser.parse(any(byte[].class), eq("mapping.csv"))).thenReturn(parsed);
        when(drive.snapshotHash(List.of(workbook, oversized))).thenReturn("snapshot-1");
        when(repository.replaceScan(
                eq(batchId), eq(schoolId), eq("workbook-file"), eq("mapping.csv"),
                isNull(), eq("snapshot-1"), any(), any())).thenReturn(review);

        service.scan(batchId);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RowInput>> rows = ArgumentCaptor.forClass(List.class);
        verify(repository).replaceScan(
                eq(batchId), eq(schoolId), eq("workbook-file"), eq("mapping.csv"),
                isNull(), eq("snapshot-1"), any(), rows.capture());
        assertThat(rows.getValue()).singleElement().satisfies(row -> {
            assertThat(row.status()).isEqualTo("ERROR");
            assertThat(row.message()).contains("larger than 20 MB");
        });
        verify(repository, never()).studentByAdmission(anyLong(), any(), any());
    }

    @Test
    void acceptsCameraImagesAboveStandardUploadLimitDuringScan() {
        UUID batchId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch draft = batch(batchId, schoolId, "DRAFT", 0);
        Batch review = batch(batchId, schoolId, "REVIEW", 1);
        byte[] workbookBytes = new byte[]{1};
        DriveFile workbook = new DriveFile(
                "workbook-file", "mapping.csv", "text/csv",
                100L, "workbook-checksum", sha256(workbookBytes), "2026-07-31T00:00:00Z");
        DriveFile cameraImage = new DriveFile(
                "photo-file", "DSC5236.jpg", "image/jpeg",
                6L * 1024 * 1024, "photo-checksum", sha256("camera-image"),
                "2026-07-31T00:00:00Z");
        var parsed = new PhotoImportWorkbookParser.ParsedWorkbook(
                "Sheet1",
                List.of(new PhotoImportWorkbookParser.WorkbookRow(
                        2, "ADM-1", "Student One", "I", "A", "5236")),
                List.of("AdmissionNo", "Name", "Class", "Section", "ImageNo"));
        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(draft);
        when(drive.listFiles("folder-1")).thenReturn(List.of(workbook, cameraImage));
        when(drive.download(workbook, PhotoImportWorkbookParser.MAX_WORKBOOK_BYTES))
                .thenReturn(workbookBytes);
        when(parser.parse(any(byte[].class), eq("mapping.csv"))).thenReturn(parsed);
        when(drive.snapshotHash(List.of(workbook, cameraImage))).thenReturn("snapshot-1");
        when(repository.studentByAdmission(schoolId, "ay-2026", "ADM-1"))
                .thenReturn(java.util.Optional.of(new PhotoImportRepository.StudentMatch(
                        101L, "ADM-1", "Student One", "I", 1, "A", null)));
        when(repository.replaceScan(
                eq(batchId), eq(schoolId), eq("workbook-file"), eq("mapping.csv"),
                isNull(), eq("snapshot-1"), any(), any())).thenReturn(review);

        service.scan(batchId);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RowInput>> rows = ArgumentCaptor.forClass(List.class);
        verify(repository).replaceScan(
                eq(batchId), eq(schoolId), eq("workbook-file"), eq("mapping.csv"),
                isNull(), eq("snapshot-1"), any(), rows.capture());
        assertThat(rows.getValue()).singleElement().satisfies(row -> {
            assertThat(row.status()).isEqualTo("READY");
            assertThat(row.driveFileId()).isEqualTo("photo-file");
        });
    }

    @Test
    void scansBinaryDriveFilesUsingStableRevisionWhenSha256MetadataIsUnavailable() {
        UUID batchId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch draft = batch(batchId, schoolId, "DRAFT", 0);
        Batch review = batch(batchId, schoolId, "REVIEW", 1);
        byte[] workbookBytes = "workbook".getBytes(StandardCharsets.UTF_8);
        DriveFile workbook = new DriveFile(
                "workbook-file", "mapping.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                (long) workbookBytes.length, "workbook-md5", null,
                "workbook-revision", "15", "2026-08-27T11:28:19.954Z");
        DriveFile image = new DriveFile(
                "photo-file", "DSC5236.jpg", "image/jpeg",
                100L, "photo-md5", null,
                "photo-revision", "7", "2026-08-27T11:28:20.000Z");
        var parsed = new PhotoImportWorkbookParser.ParsedWorkbook(
                "Sheet1",
                List.of(new PhotoImportWorkbookParser.WorkbookRow(
                        2, "ADM-1", "Student One", "I", "A", "5236")),
                List.of("AdmissionNo", "Name", "Class", "Section", "ImageNo"));
        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(draft);
        when(drive.listFiles("folder-1")).thenReturn(List.of(workbook, image));
        when(drive.snapshotHash(List.of(workbook, image))).thenReturn("snapshot-1");
        when(drive.download(workbook, PhotoImportWorkbookParser.MAX_WORKBOOK_BYTES))
                .thenReturn(workbookBytes);
        when(parser.parse(workbookBytes, "mapping.xlsx")).thenReturn(parsed);
        when(repository.studentByAdmission(schoolId, "ay-2026", "ADM-1"))
                .thenReturn(java.util.Optional.of(new PhotoImportRepository.StudentMatch(
                        101L, "ADM-1", "Student One", "I", 1, "A", null)));
        when(repository.replaceScan(
                eq(batchId), eq(schoolId), eq(workbook.id()), eq(workbook.name()),
                isNull(), eq("snapshot-1"), any(), any())).thenReturn(review);

        service.scan(batchId);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PhotoImportRepository.SourceInput>> sources =
                ArgumentCaptor.forClass(List.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RowInput>> rows = ArgumentCaptor.forClass(List.class);
        verify(repository).replaceScan(
                eq(batchId), eq(schoolId), eq(workbook.id()), eq(workbook.name()),
                isNull(), eq("snapshot-1"), sources.capture(), rows.capture());
        assertThat(rows.getValue()).singleElement().satisfies(row -> {
            assertThat(row.status()).isEqualTo("READY");
            assertThat(row.sourceSha256()).isNull();
        });
        assertThat(sources.getValue()).anySatisfy(source -> {
            assertThat(source.driveFileId()).isEqualTo(workbook.id());
            assertThat(source.sha256Checksum()).isEqualTo(sha256(workbookBytes));
            assertThat(source.driveHeadRevisionId()).isEqualTo("workbook-revision");
            assertThat(source.driveVersion()).isEqualTo("15");
        });
    }

    @Test
    void scansNativeGoogleSheetUsingVersionedXlsxExport() {
        UUID batchId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch draft = batch(batchId, schoolId, "DRAFT", 0);
        Batch review = batch(batchId, schoolId, "REVIEW", 1);
        byte[] exportedXlsx = "exported-xlsx".getBytes(StandardCharsets.UTF_8);
        DriveFile workbook = new DriveFile(
                "sheet-file", "Adm_No_Image_map", "application/vnd.google-apps.spreadsheet",
                11_108L, null, null, null, "9", "2026-08-28T21:52:31.834Z");
        DriveFile image = new DriveFile(
                "photo-file", "DSC5236.jpg", "image/jpeg", 100L,
                "photo-md5", sha256("photo"), "2026-08-28T21:45:11.000Z");
        var parsed = new PhotoImportWorkbookParser.ParsedWorkbook(
                "Sheet1",
                List.of(new PhotoImportWorkbookParser.WorkbookRow(
                        2, "ADM-1", "Student One", "I", "A", "5236")),
                List.of("AdmissionNo", "Name", "Class", "Section", "ImageNo"));
        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(draft);
        when(drive.listFiles("folder-1")).thenReturn(List.of(workbook, image));
        when(drive.snapshotHash(List.of(workbook, image))).thenReturn("snapshot-1");
        when(drive.download(workbook, PhotoImportWorkbookParser.MAX_WORKBOOK_BYTES))
                .thenReturn(exportedXlsx);
        when(parser.parse(exportedXlsx, "Adm_No_Image_map.xlsx")).thenReturn(parsed);
        when(repository.studentByAdmission(schoolId, "ay-2026", "ADM-1"))
                .thenReturn(java.util.Optional.of(new PhotoImportRepository.StudentMatch(
                        101L, "ADM-1", "Student One", "I", 1, "A", null)));
        when(repository.replaceScan(
                eq(batchId), eq(schoolId), eq(workbook.id()), eq("Adm_No_Image_map.xlsx"),
                isNull(), eq("snapshot-1"), any(), any())).thenReturn(review);

        service.scan(batchId);

        verify(parser).parse(exportedXlsx, "Adm_No_Image_map.xlsx");
        verify(storage).uploadImportFile(
                any(), any(), eq(exportedXlsx),
                eq("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
                eq("Adm_No_Image_map.xlsx"));
        verify(repository).replaceScan(
                eq(batchId), eq(schoolId), eq(workbook.id()), eq("Adm_No_Image_map.xlsx"),
                isNull(), eq("snapshot-1"), any(), any());
    }

    @Test
    void rejectsPreviouslyProcessedDriveSnapshotBeforeDownloadingAnything() {
        UUID batchId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch draft = batch(batchId, schoolId, "DRAFT", 0);
        DriveFile workbook = new DriveFile(
                "workbook-file", "mapping.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                100L, "workbook-checksum", sha256("workbook"), "2026-07-31T00:00:00Z");
        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(draft);
        when(drive.listFiles("folder-1")).thenReturn(List.of(workbook));
        when(drive.snapshotHash(List.of(workbook))).thenReturn("snapshot-1");
        when(repository.terminalSnapshotExists(batchId, schoolId, "folder-1", "snapshot-1"))
                .thenReturn(true);

        assertThatThrownBy(() -> service.scan(batchId))
                .isInstanceOf(DrivePhotoImportException.class)
                .hasMessageContaining("already processed");

        verify(drive, never()).download(any(), anyLong());
        verify(parser, never()).parse(any(), any());
        verify(storage, never()).uploadImportFile(any(), any(), any(), any(), any());
        verify(repository, never()).replaceScan(any(), anyLong(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void scanFailsClosedWhenDriveSha256IsMissingOrMalformed() {
        UUID batchId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch draft = batch(batchId, schoolId, "DRAFT", 0);
        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(draft);

        DriveFile missing = new DriveFile(
                "workbook-file", "mapping.csv", "text/csv", 100L,
                "legacy-md5", null, "2026-07-31T00:00:00Z");
        when(drive.listFiles("folder-1")).thenReturn(List.of(missing));
        assertThatThrownBy(() -> service.scan(batchId))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no stable Google Drive revision evidence");

        DriveFile malformed = new DriveFile(
                missing.id(), missing.name(), missing.mimeType(), missing.size(),
                missing.md5Checksum(), "not-a-sha256", missing.modifiedTime());
        when(drive.listFiles("folder-1")).thenReturn(List.of(malformed));
        assertThatThrownBy(() -> service.scan(batchId))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("SHA-256 checksum is malformed");

        verify(drive, never()).download(any(), anyLong());
        verify(repository, never()).replaceScan(any(), anyLong(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void operatorCanCorrectMappingAndCropDuringReview() {
        UUID batchId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch review = batch(batchId, schoolId, "REVIEW", 0);
        DriveFile correctedPhoto = new DriveFile(
                "photo-6001", "DSC6001.jpg", "image/jpeg", 100L,
                "checksum-6001", sha256("corrected-photo"), "2026-07-31T00:00:00Z");
        ImportRow current = new ImportRow(
                UUID.randomUUID(), batchId, schoolId, 2, "BAD-ADM", "Student One",
                "I", "A", "5001", null, null, null, "ERROR", "No match",
                null, null, null, 0.5, 0.5, false, null, null);
        ImportRow saved = new ImportRow(
                current.id(), batchId, schoolId, 2, "ADM-1", "Student One",
                "I", "A", "6001", correctedPhoto.id(), correctedPhoto.name(), 101L,
                "READY", "Matched by school, academic year and AdmissionNo", null, null,
                correctedPhoto.md5Checksum(), 0.25, 0.75, true, null, null);
        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(review);
        when(repository.rows(batchId, schoolId)).thenReturn(List.of(current));
        when(repository.sourceFiles(batchId, schoolId)).thenReturn(List.of(correctedPhoto));
        when(repository.studentByAdmission(schoolId, "ay-2026", "ADM-1"))
                .thenReturn(java.util.Optional.of(new PhotoImportRepository.StudentMatch(
                        101L, "ADM-1", "Student One", "I", 1, "A", null)));
        when(repository.updateReviewRow(
                eq(batchId), eq(schoolId), eq(current.id()), any(RowInput.class), eq(0.25), eq(0.75)))
                .thenReturn(saved);

        var result = service.updateRow(
                batchId,
                current.id(),
                new PhotoImportService.RowReviewUpdate("ADM-1", "6001", false, 0.25, 0.75));

        ArgumentCaptor<RowInput> row = ArgumentCaptor.forClass(RowInput.class);
        verify(repository).updateReviewRow(
                eq(batchId), eq(schoolId), eq(current.id()), row.capture(), eq(0.25), eq(0.75));
        assertThat(row.getValue().status()).isEqualTo("READY");
        assertThat(row.getValue().driveFileId()).isEqualTo("photo-6001");
        assertThat(result.get("row")).isSameAs(saved);
    }

    @Test
    void operationsUserCannotReadBatchFromAnotherSchool() {
        UUID batchId = UUID.randomUUID();
        setOperatorSuperadminTenant(7L);
        when(repository.batchSchoolId(batchId)).thenReturn(8L);

        assertThatThrownBy(() -> service.detail(batchId))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("403 FORBIDDEN");

        verify(repository, never()).batch(batchId, 8L);
        verify(repository, never()).rows(batchId, 8L);
    }

    @Test
    void resultCsvNeutralizesSpreadsheetFormulasAndReportsEvidence() {
        UUID batchId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch completed = batch(batchId, schoolId, "COMPLETED", 0);
        DriveFile file = new DriveFile(
                "photo-5001", "DSC5001.jpg", "image/jpeg", 100L,
                "checksum-5001", "2026-07-31T00:00:00Z");
        ImportRow source = row(batchId, schoolId, 1, file);
        ImportRow applied = new ImportRow(
                source.id(), source.batchId(), source.schoolId(), source.excelRow(),
                source.admissionNo(), "=HYPERLINK(\"https://bad.example\")", source.className(),
                source.sectionName(), source.imageNo(), source.driveFileId(), source.driveFileName(),
                source.studentId(), "APPLIED", "Portrait imported", source.priorPhotoKey(),
                "final-key", source.sourceChecksum(), 0.5, 0.5, false,
                "source-evidence-key", OffsetDateTime.parse("2026-07-31T01:00:00Z"));
        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(completed);
        when(repository.rows(batchId, schoolId)).thenReturn(List.of(applied));

        String csv = service.resultCsv(batchId);

        assertThat(csv).contains("\"'=HYPERLINK(\"\"https://bad.example\"\")\"");
        assertThat(csv).contains(",true\r\n");
    }

    @Test
    void executeProcessesOneBoundedChunkPerRequest() {
        UUID batchId = UUID.randomUUID();
        long schoolId = 7L;
        TenantContext.set(new TenantContext(
                42L,
                "operations@example.com",
                "OPERATOR_SUPERADMIN",
                null,
                null,
                Set.of(schoolId),
                Set.of("student:photo-import")));

        Batch frozen = batch(batchId, schoolId, "FROZEN", 12);
        Batch executing = batch(batchId, schoolId, "EXECUTING", 2);
        byte[] downloadedSource = new byte[]{1, 2, 3};
        List<DriveFile> files = new ArrayList<>();
        List<ImportRow> rows = new ArrayList<>();
        for (int index = 0; index < 12; index++) {
            DriveFile file = new DriveFile(
                    "file-" + index,
                    "DSC" + (5000 + index) + ".jpg",
                    "image/jpeg",
                    100L,
                    "checksum-" + index,
                    sha256(downloadedSource),
                    "2026-07-31T00:00:00Z");
            files.add(file);
            rows.add(row(batchId, schoolId, index, file));
        }

        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(frozen);
        when(repository.currentAcademicYearId(schoolId)).thenReturn("ay-2026");
        when(drive.listFiles("folder-1")).thenReturn(files);
        when(drive.snapshotHash(files)).thenReturn("snapshot-1");
        when(repository.startExecution(batchId, schoolId, 42L)).thenReturn(executing);
        when(repository.rows(batchId, schoolId)).thenReturn(rows);
        when(drive.download(any(DriveFile.class), anyLong())).thenReturn(downloadedSource);
        when(storage.normalizePortrait(
                any(byte[].class), eq("image/jpeg"), eq(0.5), eq(0.5), eq(20L * 1024 * 1024)))
                .thenReturn(new byte[]{9, 8, 7});
        when(repository.applyPhoto(
                eq(executing), any(ImportRow.class), any(byte[].class), eq("image/jpeg"),
                any(String.class), any(byte[].class)))
                .thenReturn("photo-key");
        when(repository.finishExecution(batchId, schoolId)).thenReturn(executing);

        Batch result = service.execute(batchId);

        assertThat(result.status()).isEqualTo("EXECUTING");
        verify(drive, org.mockito.Mockito.times(10)).download(any(DriveFile.class), anyLong());
        verify(storage, org.mockito.Mockito.times(10)).normalizePortrait(
                any(byte[].class), eq("image/jpeg"), eq(0.5), eq(0.5), eq(20L * 1024 * 1024));
        verify(repository, org.mockito.Mockito.times(10))
                .applyPhoto(eq(executing), any(ImportRow.class), any(byte[].class), eq("image/jpeg"),
                        any(String.class), any(byte[].class));
    }

    @Test
    void resumedExecutionIgnoresUnrelatedFolderDriftButStillValidatesTheFrozenSource() {
        UUID batchId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch reviewed = batch(batchId, schoolId, "EXECUTING", 1);
        Batch executing = batch(batchId, schoolId, "EXECUTING", 1);
        byte[] downloaded = new byte[]{1, 2, 3};
        DriveFile frozenSource = new DriveFile(
                "file-1", "DSC5000.jpg", "image/jpeg", 3L,
                "legacy-md5", sha256(downloaded), "2026-07-31T00:00:00Z");
        DriveFile unrelatedUpload = new DriveFile(
                "unrelated", "notes.txt", "text/plain", 20L,
                "unrelated-md5", sha256("notes"), "2026-08-29T08:14:30Z");
        ImportRow importRow = row(batchId, schoolId, 0, frozenSource);

        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(reviewed);
        when(repository.currentAcademicYearId(schoolId)).thenReturn("ay-2026");
        when(drive.listFiles("folder-1")).thenReturn(List.of(frozenSource, unrelatedUpload));
        when(repository.startExecution(batchId, schoolId, 42L)).thenReturn(executing);
        when(repository.sourceFiles(batchId, schoolId)).thenReturn(List.of(frozenSource));
        when(repository.rows(batchId, schoolId)).thenReturn(List.of(importRow));
        when(drive.download(frozenSource, 20L * 1024 * 1024)).thenReturn(downloaded);
        when(storage.normalizePortrait(
                downloaded, "image/jpeg", 0.5, 0.5, 20L * 1024 * 1024))
                .thenReturn(new byte[]{9, 8, 7});
        when(repository.applyPhoto(
                eq(executing), eq(importRow), eq(downloaded), eq("image/jpeg"),
                eq(sha256(downloaded)), any(byte[].class)))
                .thenReturn("photo-key");
        when(repository.finishExecution(batchId, schoolId)).thenReturn(executing);

        service.execute(batchId);

        verify(drive, never()).snapshotHash(any());
        verify(repository).applyPhoto(
                eq(executing), eq(importRow), eq(downloaded), eq("image/jpeg"),
                eq(sha256(downloaded)), any(byte[].class));
        verify(repository, never()).markRowFailed(any(), anyLong(), any());
    }

    @Test
    void firstExecutionStillRejectsWholeFolderDriftBeforeAnyWrite() {
        UUID batchId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch frozen = batch(batchId, schoolId, "FROZEN", 1);
        DriveFile changed = new DriveFile(
                "file-1", "DSC5000.jpg", "image/jpeg", 3L,
                "legacy-md5", sha256(new byte[]{9, 9, 9}), "2026-08-29T08:14:30Z");

        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(frozen);
        when(repository.currentAcademicYearId(schoolId)).thenReturn("ay-2026");
        when(drive.listFiles("folder-1")).thenReturn(List.of(changed));
        when(drive.snapshotHash(List.of(changed))).thenReturn("changed-snapshot");

        assertThatThrownBy(() -> service.execute(batchId))
                .isInstanceOf(DrivePhotoImportException.class)
                .hasMessageContaining("changed after review");

        verify(repository, never()).startExecution(any(), anyLong(), any());
        verify(drive, never()).download(any(), anyLong());
        verify(repository, never()).applyPhoto(any(), any(), any(), any(), any(), any());
    }

    @Test
    void executionRejectsDownloadedBytesThatDoNotMatchCertifiedSha256() {
        UUID batchId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch frozen = batch(batchId, schoolId, "FROZEN", 1);
        Batch executing = batch(batchId, schoolId, "EXECUTING", 1);
        DriveFile file = new DriveFile(
                "file-1", "DSC5000.jpg", "image/jpeg", 3L,
                "legacy-md5", sha256(new byte[]{1, 2, 3}), "2026-07-31T00:00:00Z");
        ImportRow importRow = row(batchId, schoolId, 0, file);

        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(frozen);
        when(repository.currentAcademicYearId(schoolId)).thenReturn("ay-2026");
        when(drive.listFiles("folder-1")).thenReturn(List.of(file));
        when(drive.snapshotHash(List.of(file))).thenReturn("snapshot-1");
        when(repository.startExecution(batchId, schoolId, 42L)).thenReturn(executing);
        when(repository.rows(batchId, schoolId)).thenReturn(List.of(importRow));
        when(drive.download(file, 20L * 1024 * 1024)).thenReturn(new byte[]{9, 9, 9});
        when(repository.finishExecution(batchId, schoolId)).thenReturn(executing);

        service.execute(batchId);

        verify(repository).markRowFailed(
                importRow.id(), schoolId, "The downloaded Drive original failed checksum verification");
        verify(storage, never()).normalizePortrait(any(), any(), anyDouble(), anyDouble(), anyLong());
        verify(repository, never()).applyPhoto(any(), any(), any(), any(), any(), any());
    }

    @Test
    void executionCertifiesDownloadedBytesWhenDriveOnlyProvidesStableRevisionEvidence() {
        UUID batchId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch frozen = batch(batchId, schoolId, "FROZEN", 1);
        Batch executing = batch(batchId, schoolId, "EXECUTING", 1);
        byte[] downloaded = new byte[]{1, 2, 3};
        DriveFile file = new DriveFile(
                "file-1", "DSC5000.jpg", "image/jpeg", 3L,
                "legacy-md5", null, "stable-revision", "9", "2026-08-27T11:28:20Z");
        ImportRow importRow = row(batchId, schoolId, 0, file);

        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(frozen);
        when(repository.currentAcademicYearId(schoolId)).thenReturn("ay-2026");
        when(drive.listFiles("folder-1")).thenReturn(List.of(file));
        when(drive.snapshotHash(List.of(file))).thenReturn("snapshot-1");
        when(repository.startExecution(batchId, schoolId, 42L)).thenReturn(executing);
        when(repository.sourceFiles(batchId, schoolId)).thenReturn(List.of(file));
        when(repository.rows(batchId, schoolId)).thenReturn(List.of(importRow));
        when(drive.download(file, 20L * 1024 * 1024)).thenReturn(downloaded);
        when(storage.normalizePortrait(
                downloaded, "image/jpeg", 0.5, 0.5, 20L * 1024 * 1024))
                .thenReturn(new byte[]{9, 8, 7});
        when(repository.applyPhoto(
                eq(executing), eq(importRow), eq(downloaded), eq("image/jpeg"),
                eq(sha256(downloaded)), any(byte[].class)))
                .thenReturn("photo-key");
        when(repository.finishExecution(batchId, schoolId)).thenReturn(executing);

        service.execute(batchId);

        verify(repository).applyPhoto(
                eq(executing), eq(importRow), eq(downloaded), eq("image/jpeg"),
                eq(sha256(downloaded)), any(byte[].class));
        verify(repository, never()).markRowFailed(any(), anyLong(), any());
    }

    @Test
    void recoveryReprocessesTheRetainedUnchangedDriveOriginal() {
        UUID batchId = UUID.randomUUID();
        UUID rowId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch completed = batch(batchId, schoolId, "COMPLETED", 0);
        byte[] original = new byte[]{1, 2, 3};
        String checksum = "5289df737df57326fcdd22597afb1fac";
        String sourceSha256 = sha256(original);
        DriveFile retained = new DriveFile(
                "drive-photo-1", "DSC5001.jpg", "image/jpeg", 3L,
                checksum, sourceSha256, "2026-07-31T00:00:00Z");
        RecoveryTarget target = new RecoveryTarget(
                rowId, batchId, schoolId, 101L, retained.id(), retained.name(), checksum,
                sourceSha256,
                "cropped-photo-key", "cropped-photo-key", completed.schoolUid());
        RecoveryPreparation preparation = new RecoveryPreparation(
                UUID.randomUUID(), "READY", null, target);
        RecoveryResult recovered = new RecoveryResult(
                rowId, "RECOVERED", "uncropped-photo-key", "Recovered");

        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(completed);
        when(repository.beginPhotoRecovery(
                batchId, schoolId, rowId, "fit-without-crop-v1", 42L)).thenReturn(preparation);
        when(drive.listFiles("folder-1")).thenReturn(List.of(retained));
        when(repository.sourceFile(batchId, schoolId, retained.id())).thenReturn(retained);
        when(drive.download(retained, 20L * 1024 * 1024)).thenReturn(original);
        when(storage.normalizePortrait(
                original, "image/jpeg", 0.5, 0.5, 20L * 1024 * 1024))
                .thenReturn(new byte[]{9, 8, 7});
        when(repository.completePhotoRecovery(
                preparation, "fit-without-crop-v1", new byte[]{9, 8, 7})).thenReturn(recovered);

        var result = service.recoverAppliedRows(batchId, List.of(rowId));

        assertThat(result.recoveredCount()).isEqualTo(1);
        assertThat(result.failedCount()).isZero();
        assertThat(result.rows()).containsExactly(recovered);
        verify(drive).download(retained, 20L * 1024 * 1024);
        verify(repository).completePhotoRecovery(
                preparation, "fit-without-crop-v1", new byte[]{9, 8, 7});
    }

    @Test
    void completedRecoveryIsIdempotentAndDoesNotReadDriveAgain() {
        UUID batchId = UUID.randomUUID();
        UUID rowId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch completed = batch(batchId, schoolId, "COMPLETED", 0);
        RecoveryTarget target = new RecoveryTarget(
                rowId, batchId, schoolId, 101L, "drive-photo-1", "DSC5001.jpg", null,
                "uncropped-photo-key", "uncropped-photo-key", completed.schoolUid());
        RecoveryPreparation preparation = new RecoveryPreparation(
                UUID.randomUUID(), "ALREADY_RECOVERED", "Already recovered", target);

        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(completed);
        when(repository.beginPhotoRecovery(
                batchId, schoolId, rowId, "fit-without-crop-v1", 42L)).thenReturn(preparation);

        var result = service.recoverAppliedRows(batchId, List.of(rowId, rowId));

        assertThat(result.selectedCount()).isEqualTo(1);
        assertThat(result.alreadyRecoveredCount()).isEqualTo(1);
        verify(drive, never()).listFiles(any());
        verify(drive, never()).download(any(), anyLong());
        verify(repository, never()).completePhotoRecovery(any(), any(), any());
    }

    @Test
    void newerStudentPhotoIsReportedAsProtectedAndPersistedProgressIsReturned() {
        UUID batchId = UUID.randomUUID();
        UUID rowId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch completed = batch(batchId, schoolId, "COMPLETED", 0);
        RecoveryTarget target = new RecoveryTarget(
                rowId, batchId, schoolId, 101L, "drive-photo-1", "DSC5001.jpg", null,
                "import-photo-key", "newer-manual-photo-key", completed.schoolUid());
        RecoveryPreparation preparation = new RecoveryPreparation(
                UUID.randomUUID(), "PROTECTED",
                "Student photo changed after this import; recovery did not overwrite it", target);
        RecoveryProgress progress = new RecoveryProgress(
                batchId, schoolId, 1, 1, 0, 1, 0, 0, 0, 100, false,
                OffsetDateTime.parse("2026-08-24T00:00:00Z"));

        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(completed);
        when(repository.beginPhotoRecovery(
                batchId, schoolId, rowId, "fit-without-crop-v1", 42L)).thenReturn(preparation);
        when(repository.photoRecoveryProgress(
                batchId, schoolId, "fit-without-crop-v1")).thenReturn(progress);

        var result = service.recoverAppliedRows(batchId, List.of(rowId));

        assertThat(result.protectedCount()).isEqualTo(1);
        assertThat(result.failedCount()).isZero();
        assertThat(result.progress()).isSameAs(progress);
        assertThat(result.rows().getFirst().status()).isEqualTo("PROTECTED");
        verify(drive, never()).listFiles(any());
        verify(drive, never()).download(any(), anyLong());
    }

    @Test
    void changedDriveSourceIsAuditedAsFailedWithoutDownloadingOrOverwriting() {
        UUID batchId = UUID.randomUUID();
        UUID rowId = UUID.randomUUID();
        UUID recoveryId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch completed = batch(batchId, schoolId, "COMPLETED", 0);
        DriveFile retained = new DriveFile(
                "drive-photo-1", "DSC5001.jpg", "image/jpeg", 3L,
                "5289df737df57326fcdd22597afb1fac", sha256("original"),
                "2026-07-31T00:00:00Z");
        DriveFile changed = new DriveFile(
                retained.id(), retained.name(), retained.mimeType(), retained.size(),
                retained.md5Checksum(), sha256("collision-resistant-change"),
                retained.modifiedTime());
        RecoveryPreparation preparation = new RecoveryPreparation(
                recoveryId, "READY", null, new RecoveryTarget(
                        rowId, batchId, schoolId, 101L, retained.id(), retained.name(),
                        retained.md5Checksum(), retained.sha256Checksum(),
                        "cropped-key", "cropped-key", completed.schoolUid()));
        RecoveryResult failed = new RecoveryResult(rowId, "FAILED", null, "Source changed");

        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(completed);
        when(repository.beginPhotoRecovery(
                batchId, schoolId, rowId, "fit-without-crop-v1", 42L)).thenReturn(preparation);
        when(drive.listFiles("folder-1")).thenReturn(List.of(changed));
        when(repository.sourceFile(batchId, schoolId, retained.id())).thenReturn(retained);
        when(repository.failPhotoRecovery(eq(recoveryId), eq(rowId), eq(schoolId), any()))
                .thenReturn(failed);

        var result = service.recoverAppliedRows(batchId, List.of(rowId));

        assertThat(result.failedCount()).isEqualTo(1);
        verify(drive, never()).download(any(), anyLong());
        verify(repository, never()).completePhotoRecovery(any(), any(), any());
        verify(repository).failPhotoRecovery(eq(recoveryId), eq(rowId), eq(schoolId),
                org.mockito.ArgumentMatchers.contains("changed after import"));
    }

    @Test
    void historicalRecoveryWithoutCertifiedSha256RequiresManualRecertification() {
        UUID batchId = UUID.randomUUID();
        UUID rowId = UUID.randomUUID();
        UUID recoveryId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch completed = batch(batchId, schoolId, "COMPLETED", 0);
        DriveFile legacy = new DriveFile(
                "drive-photo-legacy", "DSC5001.jpg", "image/jpeg", 3L,
                "5289df737df57326fcdd22597afb1fac", null, "2026-07-31T00:00:00Z");
        RecoveryPreparation preparation = new RecoveryPreparation(
                recoveryId, "READY", null, new RecoveryTarget(
                        rowId, batchId, schoolId, 101L, legacy.id(), legacy.name(),
                        legacy.md5Checksum(), null, "cropped-key", "cropped-key",
                        completed.schoolUid()));
        RecoveryResult failed = new RecoveryResult(
                rowId, "FAILED", null, "Manual recertification required");

        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(completed);
        when(repository.beginPhotoRecovery(
                batchId, schoolId, rowId, "fit-without-crop-v1", 42L)).thenReturn(preparation);
        when(drive.listFiles("folder-1")).thenReturn(List.of(legacy));
        when(repository.sourceFile(batchId, schoolId, legacy.id())).thenReturn(legacy);
        when(repository.failPhotoRecovery(eq(recoveryId), eq(rowId), eq(schoolId), any()))
                .thenReturn(failed);

        var result = service.recoverAppliedRows(batchId, List.of(rowId));

        assertThat(result.failedCount()).isEqualTo(1);
        verify(repository).failPhotoRecovery(eq(recoveryId), eq(rowId), eq(schoolId),
                org.mockito.ArgumentMatchers.contains("manual recertification is required"));
        verify(drive, never()).download(any(), anyLong());
        verify(repository, never()).completePhotoRecovery(any(), any(), any());
    }

    @Test
    void driveExecutionPreservesTheCompleteSourceFrame() throws Exception {
        UUID batchId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch frozen = batch(batchId, schoolId, "FROZEN", 1);
        Batch executing = batch(batchId, schoolId, "EXECUTING", 1);

        BufferedImage landscape = new BufferedImage(800, 400, BufferedImage.TYPE_INT_RGB);
        var graphics = landscape.createGraphics();
        graphics.setColor(Color.RED);
        graphics.fillRect(0, 0, 200, 400);
        graphics.setColor(Color.WHITE);
        graphics.fillRect(200, 0, 400, 400);
        graphics.setColor(Color.BLUE);
        graphics.fillRect(600, 0, 200, 400);
        graphics.dispose();
        ByteArrayOutputStream source = new ByteArrayOutputStream();
        ImageIO.write(landscape, "png", source);
        DriveFile file = new DriveFile(
                "file-1", "DSC5000.png", "image/png", (long) source.size(),
                "checksum-1", sha256(source.toByteArray()), "2026-07-31T00:00:00Z");
        ImportRow importRow = row(batchId, schoolId, 0, file);

        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(frozen);
        when(repository.currentAcademicYearId(schoolId)).thenReturn("ay-2026");
        when(drive.listFiles("folder-1")).thenReturn(List.of(file));
        when(drive.snapshotHash(List.of(file))).thenReturn("snapshot-1");
        when(repository.startExecution(batchId, schoolId, 42L)).thenReturn(executing);
        when(repository.rows(batchId, schoolId)).thenReturn(List.of(importRow));
        when(drive.download(file, 20L * 1024 * 1024)).thenReturn(source.toByteArray());
        when(repository.applyPhoto(
                eq(executing), eq(importRow), any(byte[].class), eq("image/png"),
                any(String.class), any(byte[].class)))
                .thenReturn("photo-key");
        when(repository.finishExecution(batchId, schoolId)).thenReturn(executing);

        StudentPhotoStorage realStorage =
                new StudentPhotoStorage("", 60, 512, 5 * 1024 * 1024, "");
        PhotoImportService realService =
                new PhotoImportService(repository, drive, parser, realStorage, folderProvisioning);

        realService.execute(batchId);

        ArgumentCaptor<byte[]> normalized = ArgumentCaptor.forClass(byte[].class);
        verify(repository).applyPhoto(
                eq(executing), eq(importRow), eq(source.toByteArray()), eq("image/png"),
                eq(sha256(source.toByteArray())), normalized.capture());
        BufferedImage stored = ImageIO.read(new ByteArrayInputStream(normalized.getValue()));
        assertThat(stored.getWidth()).isEqualTo(512);
        assertThat(stored.getHeight()).isEqualTo(256);
        assertThat(new Color(stored.getRGB(16, 128)).getRed()).isGreaterThan(200);
        assertThat(new Color(stored.getRGB(495, 128)).getBlue()).isGreaterThan(200);
    }

    @Test
    void executionFailureNamesTheDriveEvidenceThatChanged() {
        UUID batchId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch partial = batch(batchId, schoolId, "PARTIAL", 1);
        Batch executing = batch(batchId, schoolId, "EXECUTING", 1);
        DriveFile retained = new DriveFile(
                "file-1", "DSC5000.jpg", "image/jpeg", 3L,
                "legacy-md5", sha256(new byte[]{1, 2, 3}), "rev-1", "11", "2026-07-31T00:00:00Z");
        DriveFile current = new DriveFile(
                "file-1", "DSC5000.jpg", "image/jpeg", 3L,
                "legacy-md5", sha256(new byte[]{1, 2, 3}), "rev-2", "11", "2026-07-31T00:00:00Z");
        ImportRow importRow = row(batchId, schoolId, 0, retained);

        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(partial);
        when(repository.currentAcademicYearId(schoolId)).thenReturn("ay-2026");
        when(drive.listFiles("folder-1")).thenReturn(List.of(current));
        when(repository.startExecution(batchId, schoolId, 42L)).thenReturn(executing);
        when(repository.sourceFiles(batchId, schoolId)).thenReturn(List.of(retained));
        when(repository.rows(batchId, schoolId)).thenReturn(List.of(importRow));
        when(repository.finishExecution(batchId, schoolId)).thenReturn(executing);

        service.execute(batchId);

        verify(repository).markRowFailed(
                eq(importRow.id()), eq(schoolId),
                org.mockito.ArgumentMatchers.contains("Drive revision"));
        verify(drive, never()).download(any(), anyLong());
    }

    @Test
    void executionLogsEveryRowFailureWithItsDriveFileAndReason() {
        UUID batchId = UUID.randomUUID();
        long schoolId = 7L;
        setOperatorSuperadminTenant(schoolId);
        Batch partial = batch(batchId, schoolId, "PARTIAL", 1);
        Batch executing = batch(batchId, schoolId, "EXECUTING", 1);
        DriveFile retained = new DriveFile(
                "file-1", "DSC5000.jpg", "image/jpeg", 3L,
                "legacy-md5", sha256(new byte[]{1, 2, 3}), "rev-1", "11", "2026-07-31T00:00:00Z");
        DriveFile current = new DriveFile(
                "file-1", "DSC5000.jpg", "image/jpeg", 3L,
                "legacy-md5", sha256(new byte[]{1, 2, 3}), "rev-2", "11", "2026-07-31T00:00:00Z");
        ImportRow importRow = row(batchId, schoolId, 0, retained);

        when(repository.batchSchoolId(batchId)).thenReturn(schoolId);
        when(repository.studentsModuleEnabled(schoolId)).thenReturn(true);
        when(repository.batch(batchId, schoolId)).thenReturn(partial);
        when(repository.currentAcademicYearId(schoolId)).thenReturn("ay-2026");
        when(drive.listFiles("folder-1")).thenReturn(List.of(current));
        when(repository.startExecution(batchId, schoolId, 42L)).thenReturn(executing);
        when(repository.sourceFiles(batchId, schoolId)).thenReturn(List.of(retained));
        when(repository.rows(batchId, schoolId)).thenReturn(List.of(importRow));
        when(repository.finishExecution(batchId, schoolId)).thenReturn(executing);

        ch.qos.logback.classic.Logger serviceLogger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(PhotoImportService.class);
        ListAppender<ILoggingEvent> captured = new ListAppender<>();
        captured.start();
        serviceLogger.addAppender(captured);
        try {
            service.execute(batchId);
        } finally {
            serviceLogger.detachAppender(captured);
        }

        assertThat(captured.list)
                .anySatisfy(event -> {
                    assertThat(event.getLevel()).isEqualTo(Level.WARN);
                    assertThat(event.getFormattedMessage())
                            .contains("photo.import.row.failed")
                            .contains(batchId.toString())
                            .contains(importRow.id().toString())
                            .contains("file-1")
                            .contains("Drive revision");
                });
    }

    private static Batch batch(UUID id, long schoolId, String status, int readyCount) {
        OffsetDateTime now = OffsetDateTime.parse("2026-07-31T00:00:00Z");
        return new Batch(
                id,
                schoolId,
                "11111111-1111-4111-8111-111111111111",
                "Green Valley School",
                "ay-2026",
                "2026-27",
                "folder-1",
                "Class I Photos",
                "workbook-1",
                "adm_no_imag_no_mapping.xlsx",
                status,
                "snapshot-1",
                12,
                readyCount,
                0,
                0,
                12 - readyCount,
                0,
                42L,
                42L,
                now,
                now,
                now,
                null,
                now,
                now.plusDays(14),
                null,
                1L);
    }

    private static void setOperatorSuperadminTenant(long schoolId) {
        TenantContext.set(new TenantContext(
                42L,
                "operations@example.com",
                "OPERATOR_SUPERADMIN",
                null,
                null,
                Set.of(schoolId),
                Set.of("student:photo-import")));
    }

    private static ImportRow row(UUID batchId, long schoolId, int index, DriveFile file) {
        return new ImportRow(
                UUID.randomUUID(),
                batchId,
                schoolId,
                index + 2,
                "ADM-" + index,
                "Student " + index,
                "I",
                "A",
                String.valueOf(5000 + index),
                file.id(),
                file.name(),
                100L + index,
                "READY",
                "Matched",
                null,
                null,
                file.md5Checksum(),
                file.sha256Checksum(),
                0.5,
                0.5,
                false,
                null,
                null);
    }

    private static String sha256(String value) {
        return sha256(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
