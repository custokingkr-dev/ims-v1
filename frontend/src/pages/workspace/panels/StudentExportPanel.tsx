import { useEffect, useMemo, useState } from 'react';
import { Download, FileSpreadsheet, ImageOff, Images, LoaderCircle, ShieldCheck } from 'lucide-react';
import api from '../../../services/api';
import { downloadStudentExport, type StudentExportProgress } from '../../../features/students';
import { TransferProgress } from '../../../components/TransferProgress';
import { Field, ModuleShell } from '../ui';
import { userFacingError } from '../../../shared/display/errorMessage';
import { Alert } from '../../../shared/components/Alert';

interface ExportSchool {
  id: number;
  name: string;
  shortCode: string;
  studentCount: number;
  photoCount: number;
}

interface ExportContext {
  schools: ExportSchool[];
  fileNameRule: string;
  workbookFileName: string;
}

function safeArchiveName(shortCode: string): string {
  const code = shortCode.toLowerCase().replace(/[^a-z0-9_-]+/g, '-').replace(/(^-+|-+$)/g, '') || 'school';
  return `${code}-student-details-and-photos-${new Date().toISOString().slice(0, 10)}.zip`;
}

function errorMessage(error: any): string {
  // Falling back to the Error's own message printed whatever was thrown: a TypeError from this
  // panel reached the page, in red, reading "Cannot read properties of undefined".
  return userFacingError(error, 'Unable to prepare the student export.');
}

function formatBytes(bytes: number): string {
  if (bytes < 1024 * 1024) return `${Math.max(0, bytes / 1024).toFixed(bytes >= 1024 ? 1 : 0)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

export function StudentExportPanel() {
  const [context, setContext] = useState<ExportContext | null>(null);
  const [schoolId, setSchoolId] = useState<number | ''>('');
  const [loading, setLoading] = useState(true);
  const [downloading, setDownloading] = useState(false);
  const [exportProgress, setExportProgress] = useState<StudentExportProgress | null>(null);
  const [notice, setNotice] = useState<{ tone: 'ok' | 'bad'; text: string } | null>(null);

  useEffect(() => {
    let active = true;
    api.get<ExportContext>('/students/export/context')
      .then(response => {
        if (!active) return;
        setContext(response.data);
      })
      .catch(error => active && setNotice({ tone: 'bad', text: errorMessage(error) }))
      .finally(() => active && setLoading(false));
    return () => { active = false; };
  }, []);

  const selected = useMemo(
    () => context?.schools?.find(school => school.id === Number(schoolId)),
    [context?.schools, schoolId],
  );
  const missingPhotos = selected ? Math.max(0, selected.studentCount - selected.photoCount) : 0;
  const exportPercent = exportProgress?.percent
    ?? (exportProgress?.totalBytes
      ? (exportProgress.loadedBytes / exportProgress.totalBytes) * 100
      : exportProgress?.phase === 'saving' && !downloading ? 100 : undefined);

  const progressLabel = exportProgress?.serverPhase === 'PHOTOS'
    ? 'Packing student photos'
    : exportProgress?.serverPhase === 'WORKBOOK' ? 'Building Excel workbook'
      : exportProgress?.serverPhase === 'FINALIZING' ? 'Finalizing secure archive'
        : exportProgress?.serverPhase === 'COMPLETED' ? 'Student export complete'
          : exportProgress?.serverPhase === 'FAILED' ? 'Student export stopped'
          : exportProgress?.phase === 'preparing' ? 'Preparing secure archive'
            : exportProgress?.phase === 'downloading' ? 'Downloading archive' : 'Saving archive';

  const download = async () => {
    if (!selected || downloading) return;
    setDownloading(true);
    setExportProgress({ phase: 'preparing', loadedBytes: 0 });
    setNotice(null);
    try {
      const result = await downloadStudentExport(
        selected.id,
        safeArchiveName(selected.shortCode),
        progress => setExportProgress(progress),
      );
      if (result === 'saved') {
        setExportProgress(current => ({
          phase: 'saving',
          loadedBytes: current?.totalBytes || current?.loadedBytes || 0,
          totalBytes: current?.totalBytes,
          percent: 100,
          serverPhase: 'COMPLETED',
          processedStudents: current?.totalStudents,
          totalStudents: current?.totalStudents,
          exportedPhotos: current?.exportedPhotos,
          missingPhotos: current?.missingPhotos,
        }));
        setNotice({
          tone: 'ok',
          text: `Downloaded ${selected.name}: ${selected.studentCount.toLocaleString()} student rows and up to ${selected.photoCount.toLocaleString()} photos.`,
        });
      } else {
        setExportProgress(null);
      }
    } catch (error) {
      setExportProgress(current => current ? { ...current, serverPhase: 'FAILED' } : null);
      setNotice({ tone: 'bad', text: errorMessage(error) });
    } finally {
      setDownloading(false);
    }
  };

  return (
    <ModuleShell
      title="Student details & photos"
      subtitle="Download a school's current student records and portraits for ID-card production."
    >
      <div className="ck-card ck-export-card">
        <div className="ck-card-h">
          <div>
            <div className="ck-card-t">School export</div>
            <div className="ck-card-sub">Your school access is checked again by the server when the archive is requested.</div>
          </div>
          <ShieldCheck size={24} aria-hidden="true" />
        </div>
        <div className="ck-form-body ck-export-body">
          {loading ? (
            <div className="ck-inline-status" role="status">
              <LoaderCircle className="spin" size={18} aria-hidden="true" /> Loading enabled schools…
            </div>
          ) : context?.schools?.length ? (
            <>
              <Field label="School">
                <select aria-label="School" value={schoolId} onChange={event => {
                  setSchoolId(event.target.value ? Number(event.target.value) : '');
                  setExportProgress(null);
                  setNotice(null);
                }}>
                  <option value="">Select a school</option>
                  {context.schools.map(school => (
                    <option key={school.id} value={school.id}>
                      {school.name} ({school.shortCode})
                    </option>
                  ))}
                </select>
              </Field>

              {selected ? (
                // Three readings of the selected school. They were cards nested in the export card;
                // a divided row keeps them together as one fact about the archive.
                <dl className="ck-export-facts">
                  <div>
                    <FileSpreadsheet size={18} aria-hidden="true" />
                    <dt>Student rows in Excel</dt>
                    <dd>{selected.studentCount.toLocaleString()}</dd>
                  </div>
                  <div>
                    <Images size={18} aria-hidden="true" />
                    <dt>Photos currently mapped</dt>
                    <dd>{selected.photoCount.toLocaleString()}</dd>
                  </div>
                  <div>
                    <ImageOff size={18} aria-hidden="true" />
                    <dt>Rows without a mapped photo</dt>
                    <dd>{missingPhotos.toLocaleString()}</dd>
                  </div>
                </dl>
              ) : null}

              <p className="ts ck-export-help">
                The ZIP contains <strong>{context.workbookFileName}</strong> and a <strong>photos</strong> folder.
                {' '}{context.fileNameRule} Use Chrome or Edge for large schools so the file streams directly to disk.
              </p>
              <div>
                <button type="button" className="ck-btn ck-btn-primary" disabled={!selected || downloading} onClick={download}>
                  {downloading ? <LoaderCircle className="spin" size={16} /> : <Download size={16} />}
                  {downloading ? 'Preparing and downloading…' : 'Download Excel and all photos'}
                </button>
              </div>
              {exportProgress ? (
                <TransferProgress
                  label={progressLabel}
                  value={exportPercent}
                  valueLabel={exportPercent == null ? undefined : `${Math.round(exportPercent)}%`}
                  detail={exportProgress.serverPhase === 'PHOTOS' && exportProgress.totalStudents
                    ? `${exportProgress.processedStudents?.toLocaleString() || 0} of ${exportProgress.totalStudents.toLocaleString()} student records packed; `
                      + `${exportProgress.exportedPhotos?.toLocaleString() || 0} photos added and ${exportProgress.missingPhotos?.toLocaleString() || 0} missing.`
                    : exportProgress.serverPhase === 'WORKBOOK'
                      ? 'Photos are packed. Building the student-details workbook…'
                      : exportProgress.serverPhase === 'FINALIZING'
                        ? 'Closing the ZIP archive and verifying its final entries…'
                        : exportProgress.phase === 'preparing'
                          ? `Gathering ${selected?.studentCount.toLocaleString() || 0} rows and up to ${selected?.photoCount.toLocaleString() || 0} photos…`
                          : exportProgress.phase === 'downloading'
                      ? exportProgress.totalBytes
                        ? `${formatBytes(exportProgress.loadedBytes)} of ${formatBytes(exportProgress.totalBytes)} transferred directly to your selected file.`
                        : 'The server is streaming the archive directly to your selected file; its final size is not known yet.'
                      : downloading ? 'Finishing the ZIP file on disk…' : 'The ZIP file is ready on disk.'}
                  tone={exportProgress.serverPhase === 'FAILED'
                    ? 'error'
                    : !downloading && notice?.tone === 'ok' ? 'complete' : 'active'}
                />
              ) : null}
            </>
          ) : (
            <div>No enabled schools are available for export. An Operator Superadmin can check school availability and export access.</div>
          )}
          {notice ? (
            <Alert tone={notice.tone === 'ok' ? 'success' : 'danger'} className="ck-alert-flush">{notice.text}</Alert>
          ) : null}
        </div>
      </div>
    </ModuleShell>
  );
}
