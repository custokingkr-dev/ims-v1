import { beforeEach, describe, expect, it, vi } from 'vitest';
import api from '../../../services/api';
import { workflowApi } from './api';
import { currentUploadedDesigns } from './designFiles';
import type { DesignFile } from './types';

vi.mock('../../../services/api', () => ({ default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() } }));
const file = (id: number, assetKind: string, uploadedAt: string, supersededAt: string | null = null): DesignFile => ({
  id, assetKind, uploadedAt, supersededAt, contentType: 'image/png', sizeBytes: 5, originalFilename: `${id}.png`,
});
beforeEach(() => vi.resetAllMocks());

describe('current uploaded artwork', () => {
  it('keeps each active intake/reference/draft upload, excluding replaced, removed and unrelated assets', () => {
    const files = [file(1, 'DESIGN', '2026-12-13T11:00:00Z', '2026-12-13T12:00:00Z'),
      file(2, 'DESIGN', '2026-12-13T12:00:00Z'), file(3, 'PRINT_REFERENCE', '2026-12-13T12:05:00Z'),
      file(4, 'PRINT_REFERENCE', '2026-12-13T12:10:00Z'), file(5, 'DESIGN_DRAFT', '2026-12-13T13:00:00Z'),
      file(6, 'DESIGN_DRAFT', '2026-12-13T14:00:00Z', '2026-12-13T15:00:00Z'),
      file(7, 'PRE_DELIVERY_PHOTO', '2026-12-13T16:00:00Z'), file(8, 'LOGO', '2026-12-13T17:00:00Z')];
    expect(currentUploadedDesigns(files).map(item => item.id)).toEqual([5, 4, 3, 2]);
    expect(files.map(item => item.id)).toEqual([1, 2, 3, 4, 5, 6, 7, 8]);
  });
  it('compares upload instants across timezone offsets and uses the newest id for ties', () => {
    expect(currentUploadedDesigns([file(1, 'DESIGN', '2026-12-13T12:30:00+05:30'), file(2, 'DESIGN_DRAFT', '2026-12-13T07:30:00Z'), file(3, 'PRINT_REFERENCE', '2026-12-13T07:30:00Z')]).map(item => item.id)).toEqual([3, 2, 1]);
  });
  it('reads intake artwork and references from the authenticated asset ledger without changing draft management history', async () => {
    const files = [file(1, 'DESIGN', '2026-12-13T11:00:00Z'), file(2, 'PRINT_REFERENCE', '2026-12-13T12:00:00Z'),
      file(3, 'DESIGN_DRAFT', '2026-12-13T13:00:00Z', '2026-12-13T15:00:00Z'), file(4, 'DESIGN_DRAFT', '2026-12-13T14:00:00Z'), file(5, 'PRE_DELIVERY_PHOTO', '2026-12-13T15:00:00Z')];
    vi.mocked(api.get).mockResolvedValue({ data: files });
    expect((await workflowApi.uploadedDesignFiles('CK-A')).map(item => item.id)).toEqual([1, 2, 3, 4]);
    expect(api.get).toHaveBeenCalledWith('/catalog/orders/CK-A/assets');
    expect((await workflowApi.designFiles('CK-A')).map(item => item.id)).toEqual([3, 4]);
    expect(currentUploadedDesigns(await workflowApi.uploadedDesignFiles('CK-A')).map(item => item.id)).toEqual([4, 2, 1]);
  });
});
